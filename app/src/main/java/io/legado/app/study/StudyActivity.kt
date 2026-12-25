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
import study.English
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
    private var entry: StudyEntry? = null
    private var state: Progress? = null
    private var busy = false
    private var active = false
    private var token = 0L
    private var tts: TextToSpeech? = null
    private var ready = false
    private var blind = false
    private var slow = false
    private var auto = true
    private var playing = false
    private var onFinish: (() -> Unit)? = null
    private val dp get() = resources.displayMetrics.density
    private fun px(n: Int) = (n * dp).roundToInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun page(label: String) {
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(24), px(18), px(36))
        }
        setContentView(ScrollView(this).apply {
            addView(panel)
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val pad = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
                insets
            }
        })
        text(label, 22).setTypeface(null, Typeface.BOLD)
    }
    private fun text(s: String, size: Int = 16) = TextView(this).apply {
        text = s
        textSize = size.toFloat()
        setPadding(0, px(6), 0, px(6))
        panel.addView(this)
    }
    private fun row() = LinearLayout(this).also { panel.addView(it) }
    private fun button(s: String, parent: LinearLayout = panel, action: () -> Unit) {
        val b = Button(this).apply {
            text = s
            isAllCaps = false
            setOnClickListener { if (!busy) action() }
        }
        if (parent === panel) parent.addView(b, -1, -2)
        else parent.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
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
                    toast(it.message ?: "读写失败，请重新打开")
                    if (state != null) render() else if (panel.childCount == 1) button("返回剧场") { shelf() }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page("英语剧场")
        val prefs = getSharedPreferences("study", MODE_PRIVATE)
        blind = prefs.getBoolean("blind", false)
        auto = prefs.getBoolean("auto", true)
        slow = prefs.getBoolean("slow", false)
        tts = TextToSpeech(this) { status -> ui.post {
            ready = status == TextToSpeech.SUCCESS
            if (ready) tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) = complete(id, true)
                @Deprecated("Required by Android")
                override fun onError(id: String) = complete(id, false)
                override fun onStop(id: String, interrupted: Boolean) = complete(id, false)
            })
        } }
        val key = savedInstanceState?.getString("studyKey")
        if (key == null) shelf() else open(key)
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("studyKey", entry?.bookKey)
        super.onSaveInstanceState(out)
    }
    override fun onResume() { super.onResume(); active = true }
    override fun onPause() {
        active = false
        stopAudio()
        if (state != null && !busy) render()
        super.onPause()
    }
    override fun onDestroy() {
        stopAudio()
        tts?.shutdown()
        io.shutdown()
        super.onDestroy()
    }
    private fun shelf() {
        stopAudio()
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
        button("最近查词与原句") {
            task({ dao.recent() }) { words ->
                page("最近查词 · 最多 100 条")
                button("返回英语剧场") { shelf() }
                if (words.isEmpty()) text("在剧本中短按英文单词即可查词。")
                words.forEach { w ->
                    text(w.term + " · " + w.title + " / " + w.scene, 17).setTypeface(null, Typeface.BOLD)
                    text(w.english + "\n" + w.chinese).setOnClickListener { say(w.english, "en-US") {} }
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
            val alerts = book.warnings.take(3).joinToString("\n")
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
            if (resume && generation == token && active) play() else render()
        }
    }
    private fun stopAudio() {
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
            if (ok) finish() else failedVoice()
        }
    }
    private fun failedVoice() {
        stopAudio()
        toast("朗读不可用，请检查离线语音包或手动继续")
        if (state != null) render()
    }
    private fun say(s: String, lang: String, finish: () -> Unit) {
        if (!active) return
        val engine = tts
        if (!ready || engine == null) return failedVoice()
        val voice = engine.voices.orEmpty().filter {
            !it.isNetworkConnectionRequired && it.locale.language == lang.substringBefore('-')
        }.maxByOrNull { if (it.locale.toLanguageTag() == lang) 1 else 0 }
        if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) return failedVoice()
        engine.setSpeechRate(if (slow) 0.75f else 1f)
        val id = (++token).toString()
        onFinish = finish
        if (engine.speak(English.forSpeech(s), TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS)
            failedVoice()
    }
    private fun play() {
        val p = state ?: return
        stopAudio()
        playing = p.player.speaking() || p.player.phase == Phase.DELAY
        render()
        if (p.player.speaking()) {
            say(p.player.text(), p.player.language()) { commit(p.spoken(), auto) }
        } else if (p.player.phase == Phase.DELAY) {
            val current = token
            ui.postDelayed({ if (active && current == token) commit(p.elapsed(), auto) }, 1000)
        }
    }
    private fun lookup(line: Script.Line, value: String) {
        if (busy) return
        val e = entry ?: return
        val p = state ?: return
        stopAudio()
        render()
        val word = StudyWord(e.bookKey, p.player.scene.id, line.id, value, e.title,
            line.role, line.en, line.zh, System.currentTimeMillis())
        task({ dao.remember(word) }) {
            if (!active) return@task
            val i = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT, value)
                .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            runCatching { startActivity(i) }.onFailure {
                AlertDialog.Builder(this).setTitle(value).setMessage(line.zh)
                    .setPositiveButton("复制") { _, _ ->
                        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("英语", value))
                    }.setNegativeButton("关闭", null).show()
            }
        }
    }
    private fun showLine(p: Progress, l: Script.Line) {
        val current = p.player.lineId == l.id
        text((if (current) "▶  " else "") + l.role, 14)
        if (blind && l.target == null && !p.revealed.contains(p.player.scene.id + "/" + l.id)) {
            val r = row()
            button("重听", r) { stopAudio(); render(); say(l.en, "en-US") {} }
            button("揭晓原文", r) { commit(p.reveal(l.id), false) }
            return
        }
        val v = text(l.en, 19)
        if (current) v.setTypeface(null, Typeface.BOLD)
        var offset = -1
        v.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) offset = v.getOffsetForPosition(event.x, event.y)
            false
        }
        v.setOnClickListener {
            val word = English.words(l.en).firstOrNull { it.contains(offset) || it.end == offset }
            if (word != null) lookup(l, word.text(l.en))
        }
        v.setOnLongClickListener {
            if (!busy) { stopAudio(); render(); say(l.en, "en-US") {} }
            true
        }
        text(l.zh, 15).setOnLongClickListener {
            if (!busy) { stopAudio(); render(); say(l.zh, "zh-CN") {} }
            true
        }
    }
    private fun render() {
        val p = state ?: return
        val cursor = p.player
        page(entry?.title.orEmpty())
        text(position(p), 14)
        val top = row()
        button("剧场", top) { shelf() }
        button("上一幕", top) { commit(p.back(), false) }
        val modes = arrayOf("英文", "中文", "英中", "中英")
        button(modes[cursor.mode.ordinal], top) {
            stopAudio()
            render()
            AlertDialog.Builder(this).setTitle("朗读顺序").setItems(modes) { _, i ->
                commit(p.changeMode(Mode.values()[i]), false)
            }.show()
        }
        val options = row()
        fun settings() {
            stopAudio()
            getSharedPreferences("study", MODE_PRIVATE).edit().putBoolean("auto", auto)
                .putBoolean("blind", blind).putBoolean("slow", slow).apply()
            render()
        }
        button(if (slow) "0.75×" else "1.0×", options) { slow = !slow; settings() }
        button(if (blind) "盲听" else "对照", options) { blind = !blind; settings() }
        button(if (auto) "连播" else "手动", options) { auto = !auto; settings() }
        if (cursor.speaking() || cursor.phase == Phase.DELAY) {
            val controls = row()
            button(if (playing) "暂停" else "播放", controls) {
                if (playing) { stopAudio(); render() } else play()
            }
            button(if (cursor.phase == Phase.DELAY) "进入下一幕" else "跳过当前语音", controls) {
                commit(if (cursor.speaking()) p.spoken() else p.elapsed(), false)
            }
            if (cursor.phase == Phase.NARRATE) button("直接看完本幕") {
                var q = p
                while (q.player.phase == Phase.NARRATE) q = q.spoken()
                commit(q, false)
            }
        }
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
    }
}
