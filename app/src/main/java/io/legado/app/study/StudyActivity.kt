package io.legado.app.study

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.graphics.Typeface
import android.os.*
import android.speech.tts.*
import android.view.*
import android.widget.*
import io.legado.app.data.*
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ReadAloud
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import study.English
import study.ReadingText
import study.Player.Mode
import study.Player.Phase
import study.Progress
import study.Script
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Foreground-only player. Room writes complete before a changed scene can be played. */
class StudyActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val dao get() = appDb.studyDao
    private lateinit var panel: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var header: LinearLayout
    private lateinit var dock: LinearLayout
    private val prefs by lazy { getSharedPreferences("study", MODE_PRIVATE) }
    private val dictionary by lazy { Youdao(this) }
    private val lines = mutableMapOf<Pair<String,String>, StudyLine>()
    private var marked: StudyLine? = null
    private var onRange: ((Int, Int) -> Unit)? = null
    private var compact = false
    private var selecting = false
    private var wordByWord = false
    private var visibleScene: String? = null
    private var resumeOffset = 0
    private var playButton: Button? = null
    private var entry: StudyEntry? = null
    private var state: Progress? = null
    private var busy = false
    private var active = false
    private var token = 0L
    private var tts: TextToSpeech? = null
    private var ready = false
    private var initGeneration = 0
    private var originalVoice: Voice? = null
    private var engineSetting = "reader"
    private var enginePackage: String? = null
    private var httpFallback = false
    private var lastRate: Float? = null
    private var blind = false
    private var slow = false
    private var auto = true
    private var playing = false
    private var onFinish: (() -> Unit)? = null
    private val dp get() = resources.displayMetrics.density
    private fun px(n: Int) = (n * dp).roundToInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun page(label: String, scene: String? = null) {
        val y = if (scene != null && visibleScene == scene && ::scroll.isInitialized) scroll.scrollY else 0
        visibleScene = scene
        lines.clear()
        marked = null
        playButton = null
        header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(3), px(12), 0)
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(8), px(18), px(36))
        }
        scroll = ScrollView(this).apply { addView(panel) }
        dock = LinearLayout(this).apply {
            elevation = px(4).toFloat()
            setBackgroundColor(android.graphics.Color.rgb(37, 46, 58))
        }
        setContentView(FrameLayout(this).apply {
            addView(LinearLayout(this@StudyActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(header, -1, -2)
                addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            }, -1, -1)
            addView(dock, FrameLayout.LayoutParams(px(144), -2, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = px(12)
                bottomMargin = px(10)
            })
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val pad = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
                insets
            }
        })
        if (scene == null) text(label, 22).setTypeface(null, Typeface.BOLD)
        if (y > 0) scroll.apply { post { scrollTo(0, y) } }
    }
    private fun text(s: String, size: Int = 16) = TextView(this).apply {
        text = s
        textSize = size.toFloat()
        setPadding(0, px(6), 0, px(6))
        panel.addView(this)
    }
    private fun row(parent: LinearLayout = panel) = LinearLayout(this).also { parent.addView(it) }
    private fun button(s: String, parent: LinearLayout = panel, action: () -> Unit): Button {
        val b = Button(this).apply {
            text = s
            isAllCaps = false
            if (parent !== panel) {
                minWidth = 0
                minimumWidth = 0
                textSize = 14f
                setPadding(px(3), 0, px(3), 0)
            }
            if (parent === dock) {
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundResource(android.R.drawable.list_selector_background)
                minimumHeight = px(48)
            }
            setOnClickListener { if (!busy) action() }
        }
        if (parent === panel) parent.addView(b, -1, -2)
        else parent.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        return b
    }
    private fun <T> task(work: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        io.execute {
            val result = runCatching(work)
            ui.post {
                busy = false
                if (isFinishing || isDestroyed) return@post
                result.fold(done) {
                    stopAudio()
                    if (it is IllegalArgumentException && active) {
                        AlertDialog.Builder(this).setTitle("剧本格式需要检查")
                            .setMessage(it.message).setPositiveButton("知道了", null).show()
                    } else toast(it.message ?: "读写失败，请重新打开")
                    if (state != null) render() else if (panel.childCount == 1) button("返回剧场") { shelf() }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page("英语剧场")
        compact = prefs.getBoolean("compact", true)
        wordByWord = prefs.getBoolean("wordByWord", false)
        blind = prefs.getBoolean("blind", false)
        auto = prefs.getBoolean("auto", true)
        slow = prefs.getBoolean("slow", false)
        initSpeech()
        val key = savedInstanceState?.getString("studyKey")
        if (key == null) shelf() else open(key)
    }

    private fun initSpeech() {
        stopAudio()
        tts?.shutdown()
        tts = null
        originalVoice = null
        lastRate = null
        ready = false
        val generation = ++initGeneration
        engineSetting = prefs.getString("engine", "reader") ?: "reader"
        val config = ReadAloud.ttsEngine
        val reader = GSON.fromJsonObject<SelectItem<String>>(config).getOrNull()?.value
        httpFallback = engineSetting == "reader" && config?.toLongOrNull() != null
        enginePackage = when (engineSetting) {
            "reader" -> reader?.takeIf { it.isNotBlank() }
            "offline" -> null
            else -> engineSetting
        }
        if (httpFallback) toast("普通模式使用网络语音源，剧场改用系统离线语音。可点「声音」选择本机引擎。")
        val listener = TextToSpeech.OnInitListener { status -> ui.post {
            if (generation != initGeneration || isDestroyed) return@post
            ready = status == TextToSpeech.SUCCESS
            if (ready) originalVoice = tts?.voice
            if (ready) tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) {
                    ui.post {
                        if (active && token.toString() == id && onFinish != null) onRange?.invoke(start, end)
                    }
                }
                override fun onDone(id: String) = complete(id, true)
                @Deprecated("Required by Android")
                override fun onError(id: String) = complete(id, false)
                override fun onStop(id: String, interrupted: Boolean) = complete(id, false)
            })
        } }
        val pkg = enginePackage
        tts = if (pkg.isNullOrBlank()) TextToSpeech(this, listener) else TextToSpeech(this, listener, pkg)
    }

    private fun speechSettings() {
        pauseReading()
        val engines = tts?.engines.orEmpty().distinctBy { it.name }.sortedBy { it.label }
        val ids = listOf("reader", "offline") + engines.map { it.name }
        val names = listOf("跟随阅读 · 本机 TTS", "系统引擎 · 分语言选离线音色") +
            engines.map { it.label + " · 引擎默认音色" }
        val current = if (httpFallback) "HTTP 语音源，已转系统离线"
            else engines.firstOrNull { it.name == (enginePackage ?: tts?.defaultEngine) }?.label ?: "系统默认"
        AlertDialog.Builder(this).setTitle("朗读引擎 · " + current)
            .setSingleChoiceItems(names.toTypedArray(), ids.indexOf(engineSetting)) { dialog, i ->
                fun applyEngine() {
                    prefs.edit().putString("engine", ids[i]).apply()
                    initSpeech()
                    if (state != null) render()
                    dialog.dismiss()
                }
                if (i < 2) applyEngine()
                else AlertDialog.Builder(this).setTitle(names[i])
                    .setMessage("使用该引擎自己的语言和声音设置。若配置了在线音色，朗读文本可能由引擎发送到网络。")
                    .setPositiveButton("使用") { _, _ -> applyEngine() }
                    .setNegativeButton("取消", null).show()
            }
            .setNegativeButton("关闭", null).show()
    }
    private fun configureSpeech(engine: TextToSpeech, lang: String): Boolean {
        val manual = engineSetting != "reader" && engineSetting != "offline"
        val preferDefault = engineSetting == "reader" && !httpFallback
        if (!manual) {
            val original = originalVoice
            val useDefault = preferDefault && original != null && !original.isNetworkConnectionRequired &&
                (!enginePackage.isNullOrBlank() || original.locale.language == lang.substringBefore('-'))
            val voice = if (useDefault) original else engine.voices.orEmpty().filter {
                !it.isNetworkConnectionRequired && it.locale.language == lang.substringBefore('-')
            }.maxByOrNull { if (it.locale.toLanguageTag() == lang) 1 else 0 }
            if (voice == null) return false
            if (engine.voice != voice && engine.setVoice(voice) != TextToSpeech.SUCCESS) return false
        }
        val system = AppConfig.ttsFlowSys
        if (system && !slow && lastRate == null) return true
        val base = if (system) runCatching {
            android.provider.Settings.Secure.getInt(contentResolver, "tts_default_rate", 100) / 100f
        }.getOrDefault(1f) else (AppConfig.ttsSpeechRate + 5) / 10f
        val rate = base * (if (slow) 0.75f else 1f)
        if (rate != lastRate && engine.setSpeechRate(rate) == TextToSpeech.SUCCESS) lastRate = rate
        return true
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("studyKey", entry?.bookKey)
        super.onSaveInstanceState(out)
    }
    override fun onResume() { super.onResume(); active = true }
    override fun onPause() {
        active = false
        rememberPosition()
        stopAudio()
        if (state != null && !busy) render()
        super.onPause()
    }
    override fun onDestroy() {
        stopAudio()
        initGeneration++
        tts?.shutdown()
        io.shutdown()
        super.onDestroy()
    }
    private fun shelf() {
        stopAudio()
        selecting = false
        entry = null
        state = null
        page("英语剧场")
        button("导入双语剧本 · Markdown") {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }, 82)
            }.onFailure { toast("无法打开文件选择器") }
        }
        button("体验职场对话 · 把评审会提前") {
            val key = "demo-workshop"
            task({ dao.load(key) ?: create(key, assets.open("study_workshop.md").bufferedReader().use { it.readText() }) }) { show(it) }
        }
        button("声音 · 朗读引擎") { speechSettings() }
        button("最近查词与原句") {
            task({ dao.recent() }) { words ->
                page("最近查词 · 最多 100 条")
                button("返回英语剧场") { shelf() }
                if (words.isEmpty()) text("在剧本中短按英文单词即可查词。")
                words.forEach { w ->
                    text(w.term + " · " + w.title + " / " + w.scene, 17).setTypeface(null, Typeface.BOLD)
                    text(w.english + "\n" + w.chinese).setOnClickListener { stopAudio(); say(w.english, "en-US") {} }
                }
            }
        }
        text("继续学习", 18)
        task({ dao.shelf() }) { list ->
            list.forEach { item -> button(item.title + "  ·  " + item.position) { open(item.bookKey) } }
        }
    }
    private fun open(key: String) {
        task({ checkNotNull(dao.load(key)) { "找不到剧本" } }) { show(it) }
    }
    private fun position(p: Progress) = p.player.scene.id + " · 已探索 " + p.visited.size + "/" +
        p.player.book.scenes.size + if (p.player.phase == Phase.END) " · 结局" else ""
    private fun create(key: String, source: String): StudyEntry {
        val p = Progress.start(key, source, Mode.EN)
        return StudyEntry(key, p.player.book.title ?: p.player.book.id ?: p.player.scene.id,
            source, p.save(), position(p), System.currentTimeMillis()).also { dao.insert(it) }
    }
    private fun show(e: StudyEntry) {
        task({ Progress.restore(e.bookKey, e.source, e.checkpoint) }) {
            entry = e
            state = it
            val key = "pause:" + e.bookKey
            val saved = prefs.getString(key, null)
            resumeOffset = if (it.player.speaking() && saved != null &&
                saved.substringBefore(':') == e.checkpoint.substringAfterLast('\n')) {
                saved.substringAfter(':').toIntOrNull()?.takeIf { n -> n in it.player.text().indices } ?: it.player.offset
            } else it.player.offset
            render()
        }
    }
    @Deprecated("Platform API for this standalone activity")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (code != 82 || result != RESULT_OK) return
        task({
            val source = checkNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                val buf = CharArray(8192)
                val out = StringBuilder()
                while (true) {
                    val len = reader.read(buf)
                    if (len < 0) break
                    require(out.length + len <= 500000) { "剧本超过 50 万字符，请拆分" }
                    out.append(buf, 0, len)
                }
                out.toString()
            }
            source to Script.parse(source)
        }) { (src, book) ->
            val alerts = (listOf(book.repairSummary) + book.warnings.take(3)).filter { it.isNotBlank() }.joinToString("\n")
            AlertDialog.Builder(this).setTitle(book.title ?: "导入剧本")
                .setMessage("共 " + book.scenes.size + " 幕，另存为独立副本。\n" + alerts)
                .setPositiveButton("导入") { _, _ ->
                    task({ create(UUID.randomUUID().toString(), src) }) { show(it) }
                }.setNegativeButton("取消", null).show()
        }
    }
    private fun commit(next: Progress, resume: Boolean) {
        if (busy) return
        val e = entry ?: return
        stopAudio()
        val generation = token
        task({
            val n = e.copy(checkpoint = next.save(), position = position(next), updated = System.currentTimeMillis())
            check(dao.advance(n.bookKey, e.checkpoint, n.checkpoint, n.position, n.updated) == 1) {
                "存档已变化，请从英语剧场重新打开"
            }
            n
        }) {
            entry = it
            state = next
            resumeOffset = next.player.offset
            prefs.edit().remove("pause:" + e.bookKey).apply()
            if (resume && generation == token && active) play() else render()
        }
    }
    private fun rememberPosition() {
        val e = entry ?: return
        if (state?.player?.speaking() == true) {
            val value = e.checkpoint.substringAfterLast('\n') + ":" + resumeOffset
            prefs.edit().putString("pause:" + e.bookKey, value).apply()
        }
    }
    private fun pauseReading() {
        rememberPosition()
        stopAudio()
        if (state?.player?.speaking() == true || state?.player?.phase == Phase.DELAY) playButton?.text = "播放"
    }
    private fun stopAudio() {
        onRange = null
        marked?.clear()
        marked = null
        token++
        onFinish = null
        playing = false
        tts?.stop()
    }
    private fun complete(id: String, ok: Boolean) {
        ui.post {
            if (!active || id != token.toString()) return@post
            val finish = onFinish ?: return@post
            onFinish = null
            onRange = null
            marked?.clear()
            marked = null
            if (ok) finish() else failedVoice()
        }
    }
    private fun failedVoice() {
        stopAudio()
        toast("朗读不可用，请检查离线语音包或手动继续")
        if (state != null) render()
    }
    private fun say(s: String, lang: String, target: StudyLine? = null, offset: Int = 0,
                    track: Boolean = false, finish: () -> Unit) {
        if (!active) return
        val engine = tts
        if (!ready || engine == null) return failedVoice()
        if (!configureSpeech(engine, lang)) return failedVoice()
        val mapped = ReadingText(s, offset)
        if (mapped.speech.isBlank()) { finish(); return }
        fun mark(a: Int, b: Int) {
            if (track) resumeOffset = a
            marked = target
            target?.mark(a, b)
            val v = target?.view ?: return
            if (v.layout != null) revealWord(v, a)
            else v.post { if (v.isAttachedToWindow && marked === target) revealWord(v, a) }
        }
        fun emit(phrase: String, done: () -> Unit) {
            val id = (++token).toString()
            onFinish = done
            if (engine.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS)
                failedVoice()
        }
        // A voice without timing metadata can still give exact word cues in this mode.
        if (wordByWord && lang == "en-US") {
            val chunks = Regex("\\S+").findAll(mapped.speech).iterator()
            fun step() {
                if (!chunks.hasNext()) { finish(); return }
                val chunk = chunks.next()
                mapped.highlight(chunk.range.first, chunk.range.last + 1)?.let { mark(it.start, it.end) }
                emit(chunk.value) { step() }
            }
            step()
        } else {
            marked = target
            target?.initial(offset)
            target?.view?.let { v -> v.post { if (v.isAttachedToWindow && marked === target) revealWord(v, offset) } }
            var hasCue = false
            onRange = { a, b -> mapped.highlight(a, b)?.let { hasCue = true; mark(it.start, it.end) } }
            emit(mapped.speech, finish)
            val generation = token
            // Keep the first word visible during seek. Fall back to line highlighting
            // only if the engine provides no usable ranges.
            ui.postDelayed({
                if (token == generation && onFinish != null && !hasCue)
                    target?.mark(offset, s.length)
            }, 850)
        }
    }
    private fun revealWord(v: TextView, offset: Int) {
        val layout = v.layout ?: return
        val row = layout.getLineForOffset(offset)
        val y = v.top + v.totalPaddingTop + layout.getLineTop(row)
        val end = v.top + v.totalPaddingTop + layout.getLineBottom(row)
        if (y < scroll.scrollY || end > scroll.scrollY + scroll.height - px(if (compact) 74 else 10))
            scroll.smoothScrollTo(0, (y - scroll.height / 3).coerceAtLeast(0))
    }
    private fun play() {
        val p = state ?: return
        stopAudio()
        selecting = false
        playing = p.player.speaking() || p.player.phase == Phase.DELAY
        render()
        if (p.player.speaking()) {
            val lang = p.player.language()
            say(p.player.text(), lang, lines[p.player.lineId to lang], resumeOffset, true) {
                commit(p.spoken(), auto)
            }
        } else if (p.player.phase == Phase.DELAY) {
            val current = token
            ui.postDelayed({ if (active && current == token) commit(p.elapsed(), auto) }, 1000)
        }
    }
    private fun seek(line: Script.Line, lang: String, offset: Int) {
        val p = state ?: return
        if (busy) return
        pauseReading()
        if (line.target != null && p.player.phase == Phase.WAIT) {
            // An unselected reply is an audition. Only its separate button chooses it.
            say(if (lang == "en-US") line.en else line.zh, lang, lines[line.id to lang], offset) {}
        } else {
            lines[line.id to lang]?.initial(offset)
            commit(p.seek(line.id, lang, offset), true)
        }
    }
    private fun lookup(line: Script.Line, value: String) {
        if (busy) return
        val e = entry ?: return
        val p = state ?: return
        pauseReading()
        val word = StudyWord(e.bookKey, p.player.scene.id, line.id, value, e.title,
            line.role, line.en, line.zh, System.currentTimeMillis())
        task({ dao.remember(word) }) {
            if (!active) return@task
            dictionary.lookup(value)
        }
    }
    private fun showLine(p: Progress, l: Script.Line) {
        val current = p.player.lineId == l.id
        text((if (current) "▶  " else "") + l.role, 14)
        if (blind && l.target == null && !p.revealed.contains(p.player.scene.id + "/" + l.id)) {
            val r = row()
            button("重听", r) { pauseReading(); say(l.en, "en-US") {} }
            button("揭晓原文", r) { commit(p.reveal(l.id), false) }
            return
        }
        val english = StudyLine(text(l.en, 19), l.en)
        lines[l.id to "en-US"] = english
        if (selecting) english.handles { lookup(l, it) }
        else english.gestures({ pauseReading() }, { lookup(l, it) }, { seek(l, "en-US", it) })
        val chinese = StudyLine(text(l.zh, 15), l.zh)
        lines[l.id to "zh-CN"] = chinese
        chinese.view.setOnLongClickListener { seek(l, "zh-CN", 0); true }
    }
    private fun toolbar(p: Progress) {
        header.removeAllViews()
        dock.removeAllViews()
        dock.visibility = if (compact) View.VISIBLE else View.GONE
        header.visibility = if (compact) View.GONE else View.VISIBLE
        panel.setPadding(px(18), px(8), px(18), px(if (compact) 84 else 36))
        val cursor = p.player
        val top = if (compact) dock else row(header)
        button(if (compact) "菜单" else "收起", top) {
            compact = !compact
            prefs.edit().putBoolean("compact", compact).apply()
            toolbar(p)
        }
        playButton = if (cursor.speaking() || cursor.phase == Phase.DELAY) {
            button(if (playing) "暂停" else "播放", top) {
                if (playing) { pauseReading(); render() } else play()
            }
        } else button("重听本幕", top) {
            val first = cursor.scene.lines.first()
            seek(first, if (cursor.mode == Mode.ZH || cursor.mode == Mode.ZH_EN) "zh-CN" else "en-US", 0)
        }
        if (compact) return
        button(if (selecting) "退出框选" else "框选", top) {
            pauseReading()
            selecting = !selecting
            render()
        }
        button("剧场", top) { rememberPosition(); shelf() }
        header.addView(TextView(this).apply {
            text = entry?.title.orEmpty() + " · " + position(p)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val nav = row(header)
        button("上一幕", nav) { commit(p.back(), false) }
        val modes = arrayOf("英文", "中文", "英中", "中英")
        button(modes[cursor.mode.ordinal], nav) {
            pauseReading()
            AlertDialog.Builder(this).setTitle("朗读顺序").setItems(modes) { _, i ->
                commit(p.changeMode(Mode.values()[i]), false)
            }.show()
        }
        button(if (slow) "0.75×" else "原速", nav) { slow = !slow; settings() }
        button(if (blind) "盲听" else "对照", nav) { blind = !blind; settings() }
        val options = row(header)
        button(if (auto) "连播" else "手动", options) { auto = !auto; settings() }
        button(if (wordByWord) "逐词读" else "自然读", options) { wordByWord = !wordByWord; settings() }
        if (cursor.speaking() || cursor.phase == Phase.DELAY)
            button(if (cursor.speaking()) "跳过" else "下一幕", options) {
                commit(if (cursor.speaking()) p.spoken() else p.elapsed(), false)
            }
        if (cursor.phase == Phase.NARRATE) button("看选项", options) {
            var q = p
            while (q.player.phase == Phase.NARRATE) q = q.spoken()
            commit(q, false)
        }
        button("声音", nav) { speechSettings() }
        button("帮助", options) {
            pauseReading()
            AlertDialog.Builder(this).setTitle("查词和播放")
                .setMessage("轻点英文查有道，左右拖动查短语。也可以点框选，再长按文字，拖动手柄后选有道查词。\n\n正常模式长按英文从该词开始播放，未选答复只试听。自然读依赖语音引擎返回时间点，若只有整句变红，可切换到逐词读。")
                .setPositiveButton("知道了", null)
                .setNeutralButton("重选有道入口") { _, _ ->
                    prefs.edit().remove("youdaoEntry").apply()
                    toast("下次查词时将重新检测有道入口")
                }.show()
        }
    }
    private fun settings() {
        pauseReading()
        prefs.edit().putBoolean("auto", auto).putBoolean("blind", blind).putBoolean("slow", slow)
            .putBoolean("wordByWord", wordByWord).apply()
        render()
    }
    private fun render() {
        val p = state ?: return
        val cursor = p.player
        page(entry?.title.orEmpty(), cursor.scene.id)
        toolbar(p)
        if (selecting) text("长按英文，拖动手柄后点「有道查词」", 14)

        cursor.scene.lines.forEach { showLine(p, it) }
        when (cursor.phase) {
            Phase.WAIT -> {
                text("轮到你了 · 点英文查词，按按钮选择", 16)
                cursor.scene.choices.forEachIndexed { i, l ->
                    showLine(p, l)
                    button("选择答复 " + (i + 1)) { commit(p.choose(l.id), auto) }
                }
            }
            Phase.REPLY, Phase.DELAY -> showLine(p, cursor.scene.find(cursor.lineId))
            Phase.END -> text("本条路线已结束，可返回上一幕重新选择。")
            else -> Unit
        }
        if (!playing && cursor.speaking() && !selecting) {
            lines[cursor.lineId to cursor.language()]?.initial(resumeOffset)
        }
    }
}
