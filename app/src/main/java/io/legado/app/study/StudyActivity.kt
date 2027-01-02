package io.legado.app.study

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.graphics.Typeface
import android.os.*
import android.net.Uri
import android.provider.DocumentsContract
import android.speech.tts.*
import android.view.*
import android.widget.*
import androidx.core.view.doOnLayout
import io.legado.app.data.*
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ReadAloud
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import study.NaturalCue
import study.ReadingText
import study.WordTrack
import study.Player.Mode
import study.Player.Phase
import study.PastedText
import study.Progress
import study.Script
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Foreground UI with a media service for ongoing playback. Room writes complete before a changed scene can be played. */
class StudyActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val folderWorker = Executors.newSingleThreadExecutor()
    private val folderCache by lazy { getSharedPreferences("studyFolder", MODE_PRIVATE) }
    private var shelfList: LinearLayout? = null
    private var folderLabel: TextView? = null
    private var scanning = false
    private var rescan = false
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
    private var onSpeechStart: (() -> Unit)? = null
    private var pace = 1.0
    private var immersive = true
    private var showChinese = true
    private val translationOverrides = mutableSetOf<String>()
    private val translationViews = mutableListOf<() -> Unit>()
    private var pronounce = true
    private var wordEvent: ((String, Boolean?, Boolean) -> Unit)? = null
    private var lookupVoice: String? = null
    private var pendingPlay = false
    private var initializing = false
    private var autoTease = true
    private var swipeView: ScrollView? = null
    private var swipeX = 0f
    private var swipeY = 0f
    private var swipePlaying = false
    private var visibleScene: String? = null
    private var resumeOffset = 0
    private var displayedCheckpoint: String? = null
    private var pendingScroll: Int? = null
    private val saveScroll = Runnable { saveReadingView() }
    private var playButton: Button? = null
    private var editor: PasteEditor? = null
    private var restoredDraft: PasteEditor.Draft? = null
    private var pasteBook: Script? = null
    private var pasteSelecting = false
    private var pasteFocus = false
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
    private var speedPercent = 100
    private val speed get() = speedPercent / 100f
    private val canRead get() = active || StudyPlaybackService.owns(this)
    private var savedAt = 0L
    private var speedLabel: Button? = null
    private var auto = true
    private var playing = false
    private var onFinish: (() -> Unit)? = null
    private val dp get() = resources.displayMetrics.density
    private fun px(n: Int) = (n * dp).roundToInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private val pageHost by lazy { FrameLayout(this) }
    private var slide: ValueAnimator? = null
    private var direction = 0

    private fun replacePage(incoming: View) {
        slide?.end()
        val outgoing = pageHost.getChildAt(0)
        val distance = direction * pageHost.width.toFloat()
        direction = 0
        if (pageHost.parent == null) setContentView(pageHost)
        pageHost.removeAllViews()
        pageHost.addView(incoming, -1, -1)
        incoming.requestApplyInsets()
        if (!active || outgoing == null || distance == 0f || !ValueAnimator.areAnimatorsEnabled()) return

        // Overlay retains the old layout without leaving stale buttons in the touch hierarchy.
        pageHost.overlay.add(outgoing)
        incoming.translationX = distance
        val animator = ValueAnimator.ofFloat(0f, 1f)
        slide = animator
        animator.duration = 300L
        animator.interpolator = android.view.animation.DecelerateInterpolator(1.4f)
        animator.addUpdateListener {
            val fraction = it.animatedValue as Float
            outgoing.translationX = -distance * fraction
            incoming.translationX = distance * (1f - fraction)
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                pageHost.overlay.remove(outgoing)
                incoming.translationX = 0f
                slide = null
            }
        })
        animator.start()
    }

    private fun page(label: String, scene: String? = null) {
        ui.removeCallbacks(saveScroll)
        displayedCheckpoint = if (scene == null) null else entry?.checkpoint
        val y = if (scene != null && visibleScene == scene && ::scroll.isInitialized) scroll.scrollY else 0
        if (visibleScene != scene || scene == null) translationOverrides.clear()
        translationViews.clear()
        visibleScene = scene
        speedLabel = null
        shelfList = null
        folderLabel = null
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
        replacePage(FrameLayout(this).apply {
            addView(LinearLayout(this@StudyActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(header, -1, -2)
                addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            }, -1, -1)
            addView(dock, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val pad = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
                insets
            }
        })
        // The first page is created before PhoneWindow has installed its decor.
        // Focus handles the initial attach. Subsequent pages can reuse the attached window.
        if (hasWindowFocus()) applyImmersion()
        if (scene == null) {
            pendingScroll = null
            dock.visibility = View.GONE
            text(label, 22).setTypeface(null, Typeface.BOLD)
        } else scroll.setOnScrollChangeListener { view, _, _, _, _ ->
            if (active && !playing && view === scroll) {
                ui.removeCallbacks(saveScroll)
                ui.postDelayed(saveScroll, 250L)
            }
        }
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
            if (parent !== panel && parent !== shelfList) {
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
        if (parent === panel || parent === shelfList) parent.addView(b, -1, -2)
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
        wordByWord = prefs.getBoolean("wordModeV5", false)
        showChinese = prefs.getBoolean("showChinese", true)
        immersive = prefs.getBoolean("immersive", true)
        pronounce = prefs.getBoolean("lookupAudio", true)
        blind = prefs.getBoolean("blind", false)
        auto = prefs.getBoolean("auto", true)
        autoTease = prefs.getBoolean("autoTease", true)
        speedPercent = prefs.getInt("speedPercent", if (prefs.getBoolean("slow", false)) 75 else 100).coerceIn(25, 300)
        initSpeech()
        val key = savedInstanceState?.getString("studyKey")
        restoredDraft = lastNonConfigurationInstance as? PasteEditor.Draft
        if (key == null) {
            shelf()
            restoredDraft?.let { editPaste(draft = it) }
            restoredDraft = null
        } else open(key)
    }

    private fun initSpeech() {
        stopAudio()
        tts?.shutdown()
        tts = null
        originalVoice = null
        pace = 1.0
        lastRate = null
        ready = false
        initializing = true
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
            initializing = false
            ready = status == TextToSpeech.SUCCESS
            if (ready) originalVoice = tts?.voice
            if (ready) tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {
                    ui.post {
                        if (canRead && id == token.toString()) onSpeechStart?.invoke()
                        if (canRead) wordEvent?.invoke(id, null, true)
                    }
                }
                override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) {
                    ui.post {
                        if (canRead && token.toString() == id && onFinish != null) onRange?.invoke(start, end)
                    }
                }
                override fun onDone(id: String) = complete(id, true)
                @Deprecated("Required by Android")
                override fun onError(id: String) = complete(id, false)
                override fun onStop(id: String, interrupted: Boolean) = complete(id, false)
            })
            if (pendingPlay && canRead && !busy) {
                pendingPlay = false
                if (ready) play() else failedVoice()
            }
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
        val base = if (system) runCatching {
            android.provider.Settings.Secure.getInt(contentResolver, "tts_default_rate", 100) / 100f
        }.getOrDefault(1f) else (AppConfig.ttsSpeechRate + 5) / 10f
        val rate = (base * speed).coerceAtLeast(0.01f)
        if (rate != lastRate && engine.setSpeechRate(rate) == TextToSpeech.SUCCESS) lastRate = rate
        return true
    }
    private fun formatSpeed(percent: Int = speedPercent) =
        String.format(java.util.Locale.US, "%.2f×", percent / 100.0)

    private fun speedDialog() {
        val resume = playing
        pauseReading()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(8), px(18), 0)
        }
        val value = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 26f
            text = formatSpeed()
            body.addView(this, -1, -2)
        }
        val slider = SeekBar(this).apply {
            max = 275
            progress = speedPercent - 25
            contentDescription = "朗读速度"
            minimumHeight = px(48)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, n: Int, user: Boolean) {
                    value.text = formatSpeed(n + 25)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
            body.addView(this, -1, -2)
        }
        val steps = row(body)
        button("−0.01", steps) { slider.progress -= 1 }
        button("原速", steps) { slider.progress = 75 }
        button("+0.01", steps) { slider.progress += 1 }
        val presets = row(body)
        for (percent in intArrayOf(50,75,125,150,200)) {
            button(formatSpeed(percent), presets) { slider.progress = percent - 25 }
        }
        AlertDialog.Builder(this).setTitle("朗读速度 · 0.25× 到 3.00×").setView(body)
            .setPositiveButton("应用") { _, _ ->
                speedPercent = slider.progress + 25
                pace = 1.0
                prefs.edit().putInt("speedPercent", speedPercent).apply()
                speedLabel?.text = "朗读速度 · " + formatSpeed()
            }.setNegativeButton("取消", null)
            .setOnDismissListener {
                if (state != null && active && !isFinishing && !isDestroyed) {
                    if (resume) play() else render()
                }
            }.show()
    }
    @Suppress("DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any? = editor?.snapshot()
    override fun onSaveInstanceState(out: Bundle) {
        rememberPosition()
        out.putString("studyKey", entry?.bookKey)
        super.onSaveInstanceState(out)
    }
    @Suppress("DEPRECATION")
    private fun applyImmersion() {
        if (!::scroll.isInitialized || !scroll.isAttachedToWindow || isFinishing || isDestroyed) return
        val hide = immersive && visibleScene != null
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.windowInsetsController?.let { bars ->
                if (hide) {
                    bars.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    bars.hide(WindowInsets.Type.statusBars())
                } else bars.show(WindowInsets.Type.statusBars())
            }
        } else if (hide) window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersion()
    }
    override fun onResume() {
        super.onResume()
        active = true
        if (state != null && !busy) {
            direction = 0
            render()
            val cursor = state?.player
            if (playing && cursor != null && cursor.speaking()) {
                val current = lines[cursor.lineId to cursor.language()]
                current?.initial(resumeOffset)
                current?.view?.let { view ->
                    view.post { if (view.isAttachedToWindow && view.visibility == View.VISIBLE) revealWord(view, resumeOffset) }
                }
            }
        }
        scanFolder()
    }
    override fun onPause() {
        active = false
        slide?.end()
        rememberPosition()
        // Screen off must not invalidate pending TTS, delayed jumps or a Room transition.
        if (isFinishing || (lookupVoice == null && !StudyPlaybackService.owns(this))) stopAudio()
        super.onPause()
    }
    override fun onDestroy() {
        editor?.close()
        editor = null
        rememberPosition()
        ui.removeCallbacks(saveScroll)
        stopAudio()
        initGeneration++
        tts?.shutdown()
        folderWorker.shutdownNow()
        io.shutdown()
        super.onDestroy()
    }
    private fun pickFolder() {
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents", "primary:Download/WeiXin"))
        }
        runCatching { startActivityForResult(picker, 83) }.onFailure { toast("无法打开目录选择器") }
    }
    private fun setFolder(uri: Uri?) {
        val previous = prefs.getString("scriptTree", null)
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                toast("无法保留读取权限，请选择本机微信保存文件夹")
                return
            }
        }
        prefs.edit().putString("scriptTree", uri?.toString()).apply()
        if (previous != null && previous != uri?.toString()) runCatching {
            contentResolver.releasePersistableUriPermission(Uri.parse(previous), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        folderLabel?.text = if (uri == null) "未启用自动检查" else "已选择微信保存目录"
        // The picker result is followed by onResume, which runs the scan.
    }
    private fun folderOptions() {
        val tree = prefs.getString("scriptTree", null)
        if (tree == null) { pickFolder(); return }
        AlertDialog.Builder(this).setTitle("微信剧本目录").setMessage(
            Uri.parse(tree).lastPathSegment.orEmpty() + "\n只读本目录下的 .md 和 .txt，自动导入新剧本。")
            .setPositiveButton("立即检查") { _, _ -> folderCache.edit().clear().apply(); scanFolder() }
            .setNeutralButton("更换目录") { _, _ -> pickFolder() }
            .setNegativeButton("停止检查") { _, _ -> setFolder(null) }.show()
    }
    private fun displayBooks(books: List<StudySummary>) {
        val list = shelfList ?: return
        list.removeAllViews()
        books.forEach { item -> button(item.title + "  ·  " + item.position, list) { open(item.bookKey) } }
    }
    private fun scanFolder() {
        val tree = prefs.getString("scriptTree", null) ?: return
        if (!active || isDestroyed || isFinishing) return
        if (scanning) { rescan = true; return }
        scanning = true
        folderLabel?.text = "正在检查微信目录…"
        folderWorker.execute {
            val result = runCatching {
                val message = ScriptFolder(contentResolver, folderCache).scan(Uri.parse(tree)) { src ->
                    if (prefs.getString("scriptTree", null) != tree || dao.hasSource(src)) false
                    else {
                        create("folder-" + UUID.nameUUIDFromBytes(src.toByteArray()), src)
                        true
                    }
                }
                message to dao.shelf()
            }
            ui.post {
                scanning = false
                if (isDestroyed || isFinishing) return@post
                if (prefs.getString("scriptTree", null) == tree) {
                    result.fold({ (message, books) ->
                        folderLabel?.text = "微信目录 · $message"
                        displayBooks(books)
                    }, { folderLabel?.text = "无法读取微信目录，请重新选择文件夹" })
                }
                if (rescan) { rescan = false; scanFolder() }
            }
        }
    }
    private fun shelf() {
        stopAudio()
        selecting = false
        entry = null
        state = null
        pasteBook = null
        page("英语剧场")
        button("粘贴学习") { editPaste() }
        val actions = row()
        button("微信剧本目录", actions) { folderOptions() }
        button("原阅读书架", actions) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        folderLabel = text(if (prefs.contains("scriptTree")) "已启用微信目录检查" else "首次选择微信保存文件夹，以后自动检查新剧本", 14)
        text("继续学习", 18)
        shelfList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            panel.addView(this, -1, -2)
        }
        button("导入双语剧本 · Markdown") {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }, 82)
            }.onFailure { toast("无法打开文件选择器") }
        }
        button("互动体验 · 末班车前的十分钟") {
            val key = "demo-train"
            task({ dao.load(key) ?: create(key, assets.open("study_date.md").bufferedReader().use { it.readText() }) }) { show(it) }
        }
        button("复制 AI 剧本提示词") {
            val prompt = assets.open("study_prompt.txt").bufferedReader().use { it.readText() }
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("剧本提示词", prompt))
            toast("已复制，粘贴到 AI 后追加原文")
        }
        button("体验职场对话 · 把评审会提前") {
            val key = "demo-workshop"
            task({ dao.load(key) ?: create(key, assets.open("study_workshop.md").bufferedReader().use { it.readText() }) }) { show(it) }
        }
        button("声音 · 朗读引擎") { speechSettings() }
        speedLabel = button("朗读速度 · " + formatSpeed()) { speedDialog() }
        val immersion = button(if (immersive) "阅读时隐藏状态栏 · 开" else "阅读时隐藏状态栏 · 关") {}
        immersion.setOnClickListener {
            immersive = !immersive
            prefs.edit().putBoolean("immersive", immersive).apply()
            immersion.text = if (immersive) "阅读时隐藏状态栏 · 开" else "阅读时隐藏状态栏 · 关"
        }
        val autoplay = button(if (auto) "自动播放 · 开" else "自动播放 · 关") {}
        autoplay.setOnClickListener {
            auto = !auto
            prefs.edit().putBoolean("auto", auto).apply()
            autoplay.text = if (auto) "自动播放 · 开" else "自动播放 · 关"
        }
        val choice = button(if (autoTease) "自动选挑逗 · 开" else "自动选挑逗 · 关") {}
        choice.setOnClickListener {
            autoTease = !autoTease
            prefs.edit().putBoolean("autoTease", autoTease).apply()
            choice.text = if (autoTease) "自动选挑逗 · 开" else "自动选挑逗 · 关"
        }
        val pronunciation = button(if (pronounce) "查词自动发音 · 开" else "查词自动发音 · 关") {}
        pronunciation.setOnClickListener {
            pronounce = !pronounce
            prefs.edit().putBoolean("lookupAudio", pronounce).apply()
            pronunciation.text = if (pronounce) "查词自动发音 · 开" else "查词自动发音 · 关"
        }
        button("最近查词") {
            task({ dao.recent() }) { words ->
                page("最近查词 · 最多 100 条")
                button("返回英语剧场") { shelf() }
                if (words.isEmpty()) text("在剧本中短按英文单词即可查词。")
                words.forEach { term ->
                    text(term, 19).apply {
                        setPadding(0, px(14), 0, px(14))
                        setOnClickListener { stopAudio(); say(term, "en-US", single = true) {} }
                        setOnLongClickListener { stopAudio(); openDictionary(term); true }
                    }
                }
            }
        }
        // Loading the shelf must not consume the first click while Room opens.
        val target = shelfList
        io.execute {
            val books = runCatching { dao.shelf() }
            ui.post {
                if (isDestroyed || isFinishing || target !== shelfList) return@post
                books.fold(::displayBooks) { toast("未能加载剧本列表") }
            }
        }
        if (!scanning) scanFolder()
    }
    private fun open(key: String) {
        task({ checkNotNull(dao.load(key)) { "找不到剧本" } }) { show(it) }
    }
    private fun position(p: Progress) = p.readingLabel()
    private fun create(key: String, source: String): StudyEntry {
        val p = Progress.start(key, source, Mode.EN)
        return StudyEntry(key, p.player.book.title ?: p.player.book.id ?: p.player.scene.id,
            source, p.save(), "未读 · 共 " + p.player.book.scenes.size + " 幕", System.currentTimeMillis()).also { dao.insert(it) }
    }
    private fun show(e: StudyEntry, readNow: Boolean = auto) {
        task({
            val restored = Progress.restore(e.bookKey, e.source, e.checkpoint)
            val opened = e.copy(position = position(restored), updated = System.currentTimeMillis())
            check(dao.markOpened(e.bookKey, e.checkpoint, opened.position, opened.updated) == 1) {
                "存档已变化，请从英语剧场重新打开"
            }
            opened to restored
        }) { (opened, it) ->
            entry = opened
            state = it
            val key = "pause:" + e.bookKey
            val saved = prefs.getString(key, null)
            resumeOffset = if (it.player.speaking() && saved != null &&
                saved.substringBefore(':') == e.checkpoint.substringAfterLast('\n')) {
                saved.substringAfter(':').toIntOrNull()?.takeIf { n -> n in it.player.text().indices } ?: it.player.offset
            } else it.player.offset
            pendingScroll = if (!readNow) savedScroll(e) else null
            val draft = restoredDraft
            restoredDraft = null
            if (draft != null && it.player.book.paste != null) editPaste(opened, draft)
            else if (readNow && active) play() else render()
        }
    }
    @Deprecated("Platform API for this standalone activity")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (code == 83) { setFolder(uri); return }
        if (code != 82) return
        task({
            val source = ScriptFolder.read(contentResolver, uri)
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
        stopAudio(keepSession = resume)
        val generation = token
        task({
            val n = e.copy(checkpoint = next.save(), position = position(next), updated = System.currentTimeMillis())
            check(dao.advance(n.bookKey, e.checkpoint, n.checkpoint, n.position, n.updated) == 1) {
                "存档已变化，请从英语剧场重新打开"
            }
            n
        }) {
            direction = next.route.size.compareTo(state?.route?.size ?: next.route.size)
            entry = it
            state = next
            resumeOffset = next.player.offset
            pendingScroll = null
            prefs.edit().remove("pause:" + e.bookKey).remove("screen:" + e.bookKey).apply()
            if (resume && generation == token && canRead) play() else render()
        }
    }
    // Scope the visual offset to this exact saved route and reply, not just a scene ID.
    private fun savedScroll(e: StudyEntry): Int? {
        val saved = prefs.getString("screen:" + e.bookKey, null) ?: return null
        if (saved.substringBefore(':') != e.checkpoint.substringAfterLast('\n')) return null
        return saved.substringAfter(':').toIntOrNull()?.takeIf { it >= 0 }
    }
    private fun saveReadingView() {
        val e = entry ?: return
        if (playing || busy || displayedCheckpoint != e.checkpoint || !scroll.isLaidOut || pendingScroll != null) return
        val value = e.checkpoint.substringAfterLast('\n') + ":" + scroll.scrollY
        prefs.edit().putString("screen:" + e.bookKey, value).apply()
    }
    private fun rememberPosition() {
        saveReadingView()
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
    internal fun mediaPause() {
        rememberPosition()
        stopAudio(keepSession = true)
        render()
    }
    internal fun mediaResume() {
        if (!busy && state != null && !isFinishing && !isDestroyed) play()
    }
    internal fun mediaStop() {
        pauseReading()
        render()
    }
    private fun stopAudio(keepSession: Boolean = false) {
        if (!keepSession) StudyPlaybackService.end(this)
        onRange = null
        onSpeechStart = null
        wordEvent = null
        lookupVoice = null
        pendingPlay = false
        marked?.clear()
        marked = null
        token++
        onFinish = null
        playing = false
        tts?.stop()
    }
    private fun complete(id: String, ok: Boolean) {
        ui.post {
            if (id == lookupVoice) {
                lookupVoice = null
                return@post
            }
            if (!canRead) return@post
            if (id.contains(':')) {
                wordEvent?.invoke(id, ok, false)
                return@post
            }
            if (id != token.toString()) return@post
            val finish = onFinish ?: return@post
            onFinish = null
            onSpeechStart = null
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
    // Keep a short queue so the next word can be synthesized during playback.
    private fun speakWords(engine: TextToSpeech, words: WordTrack,
                           mark: (Int, Int) -> Unit, finish: () -> Unit) {
        if (words.size() == 0) { finish(); return }
        val generation = ++token
        var queued = 0
        var completed = -1
        var shown = -1
        fun show(i: Int) {
            if (i <= shown || i >= words.size()) return
            shown = i
            val span = words.at(i)
            mark(span.start, span.end)
        }
        fun fill() {
            while (generation == token && queued < words.size() && queued <= completed + 2) {
                val i = queued++
                val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (engine.speak(words.word(i), mode, null, "$generation:$i") != TextToSpeech.SUCCESS) {
                    failedVoice()
                    return
                }
            }
        }
        wordEvent = event@{ id, ok, starting ->
            if (generation != token || !id.startsWith("$generation:")) return@event
            val i = id.substringAfter(':').toIntOrNull() ?: return@event
            if (i <= completed || i >= queued) return@event
            if (starting) show(i)
            else if (ok != true) failedVoice()
            else {
                completed = i
                if (i + 1 == words.size()) {
                    wordEvent = null
                    marked?.clear()
                    marked = null
                    finish()
                } else {
                    show(i + 1)
                    fill()
                }
            }
        }
        show(0)
        fill()
    }
    private fun say(s: String, lang: String, target: StudyLine? = null, offset: Int = 0,
                    track: Boolean = false, single: Boolean = false, finish: () -> Unit) {
        if (!canRead) return
        val engine = tts
        if (!ready || engine == null) return failedVoice()
        if (!configureSpeech(engine, lang)) return failedVoice()
        val mapped = ReadingText(s, offset)
        if (mapped.speech.isBlank()) { finish(); return }
        fun mark(a: Int, b: Int) {
            if (track) {
                resumeOffset = a
                val now = SystemClock.elapsedRealtime()
                if (now - savedAt >= 4000L) {
                    savedAt = now
                    rememberPosition()
                }
            }
            if (!active) return
            val live = if (track) state?.player?.let { lines[it.lineId to lang] } else target
            marked = live
            live?.mark(a, b)
            val v = live?.view ?: return
            if (v.visibility != View.VISIBLE) return
            if (v.layout != null) revealWord(v, a)
            else v.post { if (v.isAttachedToWindow && marked === live) revealWord(v, a) }
        }
        fun emit(phrase: String, done: () -> Unit) {
            val id = (++token).toString()
            onFinish = done
            if (engine.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS)
                failedVoice()
        }
        if (wordByWord && lang == "en-US" && !single) {
            speakWords(engine, WordTrack(s, offset), ::mark, finish)
        } else {
            marked = target
            target?.initial(offset)
            if (lang != "en-US" || single) {
                onRange = { a, b -> mapped.highlight(a, b)?.let { mark(it.start, it.end) } }
                emit(mapped.speech, finish)
                return
            }
            // One utterance per sentence. Timing never controls advancement to the next sentence.
            val ends = NaturalCue.ends(s, offset).iterator()
            var start = offset
            fun sentence() {
                if (!ends.hasNext()) { finish(); return }
                val end = ends.next()
                val raw = s.substring(0, end)
                val part = ReadingText(raw, start)
                val cue = NaturalCue(raw, start)
                start = end
                if (part.speech.isBlank()) { sentence(); return }
                val request = token + 1
                val rate = (lastRate ?: 1f).coerceIn(0.2f, 4f)
                val scale = pace / rate
                var began = 0L
                fun tick() {
                    if (!canRead || request != token || onFinish == null || cue.hasTiming()) return
                    val elapsed = SystemClock.uptimeMillis() - began
                    cue.estimate((elapsed / scale).toLong())?.let { mark(it.start, it.end) }
                    ui.postDelayed({ tick() }, 45L)
                }
                onSpeechStart = {
                    if (began == 0L) {
                        began = SystemClock.uptimeMillis()
                        tick()
                    }
                }
                onRange = { a, b ->
                    cue.exact(part.highlight(a, b))?.let { mark(it.start, it.end) }
                }
                emit(part.speech) {
                    if (began != 0L && cue.duration > 1200) {
                        val observed = (SystemClock.uptimeMillis() - began).toDouble() * rate / cue.duration
                        pace = pace * 0.55 + observed.coerceIn(0.5, 2.5) * 0.45
                    }
                    sentence()
                }
            }
            sentence()
        }
    }
    private fun revealWord(v: TextView, offset: Int) {
        val layout = v.layout ?: return
        val row = layout.getLineForOffset(offset)
        val y = v.top + v.totalPaddingTop + layout.getLineTop(row)
        val end = v.top + v.totalPaddingTop + layout.getLineBottom(row)
        if (y < scroll.scrollY || end > scroll.scrollY + scroll.height - px(64))
            scroll.smoothScrollTo(0, (y - scroll.height / 3).coerceAtLeast(0))
    }
    private fun play() {
        val p = state ?: return
        stopAudio(keepSession = true)
        selecting = false
        if (auto && autoTease && p.player.phase == Phase.WAIT) {
            val chosen = p.autoChoose()
            if (chosen !== p) {
                commit(chosen, true)
                return
            }
        }
        playing = p.player.speaking() || p.player.phase == Phase.DELAY
        if (!playing) StudyPlaybackService.end(this)
        else if (!StudyPlaybackService.begin(this, entry?.title.orEmpty(), speed)) {
            toast("无法启动后台播放，请保持剧场在前台")
        }
        render()
        if (p.player.speaking() && initializing) {
            pendingPlay = true
            return
        }
        if (p.player.speaking()) {
            val lang = p.player.language()
            val offset = if (p.player.book.paste != null && lang == "en-US" && resumeOffset == 0)
                PastedText.speechStart(p.player.scene.find(p.player.lineId)) else resumeOffset
            say(p.player.text(), lang, if (active) lines[p.player.lineId to lang] else null, offset, true) {
                commit(if (auto) p.autoSpoken(autoTease) else p.spoken(), auto)
            }
        } else if (p.player.phase == Phase.DELAY) {
            val current = token
            ui.postDelayed({ if (canRead && current == token) commit(p.elapsed(), auto) }, 1000)
        }
    }
    private fun seek(line: Script.Line, lang: String, offset: Int) {
        val p = state ?: return
        if (busy) return
        pauseReading()
        if (line.target != null && line !== p.player.selected()) {
            // An unselected reply is an audition. Only its separate button chooses it.
            say(if (lang == "en-US") line.en else line.zh, lang, lines[line.id to lang], offset) {}
        } else {
            lines[line.id to lang]?.initial(offset)
            commit(p.seek(line.id, lang, offset), true)
        }
    }
    private fun lookup(value: String) {
        if (busy || state == null) return
        val term = WordTrack.term(value)
        if (term.isEmpty()) return
        pauseReading()
        // Legacy context columns are intentionally empty. No sentence or translation is stored.
        val word = StudyWord("", "", "", term, "", "", "", "", System.currentTimeMillis())
        io.execute {
            runCatching { dao.remember(word) }.onFailure {
                ui.post { if (!isDestroyed) toast("查词记录保存失败") }
            }
        }
        openDictionary(term)
    }
    private fun openDictionary(term: String) {
        val engine = tts
        if (pronounce && ready && engine != null) {
            val id = "lookup-" + (++token)
            lookupVoice = id
            val started = runCatching {
                configureSpeech(engine, "en-US") &&
                    engine.speak(term, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
            }.getOrDefault(false)
            if (!started) lookupVoice = null
        }
        // Dispatch immediately, independent of TTS callbacks or database latency.
        dictionary.lookup(term)
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                slide?.end()
                swipeView = null
                if (state != null && !busy && !selecting && ::scroll.isInitialized) {
                    val rect = android.graphics.Rect()
                    if (scroll.getGlobalVisibleRect(rect) && rect.contains(event.x.toInt(), event.y.toInt())) {
                        swipeView = scroll
                        swipeX = event.x
                        swipeY = event.y
                        swipePlaying = playing
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> swipeView = null
            MotionEvent.ACTION_MOVE -> if (swipeView != null) {
                val dy = kotlin.math.abs(event.y - swipeY)
                if (dy > px(22) && dy > kotlin.math.abs(event.x - swipeX)) swipeView = null
            }
            MotionEvent.ACTION_UP -> {
                val start = swipeView
                swipeView = null
                val dx = event.x - swipeX
                val distance = kotlin.math.abs(dx)
                val elapsed = event.eventTime - event.downTime
                if (start != null && start === scroll && !busy && !selecting &&
                    elapsed in 0L..380L && distance >= px(88) &&
                    distance >= 2.2f * kotlin.math.abs(event.y - swipeY) &&
                    distance >= elapsed * dp * 0.42f) {
                    // Cancel any provisional phrase selection before it can launch Youdao.
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    switchScene(dx < 0, swipePlaying)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
    private fun switchScene(forward: Boolean, resume: Boolean) {
        val current = state ?: return
        if (current.player.book.paste != null) {
            val size = PastedText.PAGE_SIZE
            val page = current.player.paragraphIndex() / size
            jumpParagraph((page + if (forward) 1 else -1) * size, resume)
            return
        }
        val next = if (forward) current.nextScene(autoTease) else current.previousScene()
        if (forward && next.player.phase == Phase.WAIT && !current.player.scene.end) {
            // Multiple routes with no preferred answer. Don't silently choose the first branch.
            pauseReading()
            val scene = current.player.scene
            val choices = scene.choices.map { line ->
                scene.styles[line.id]?.let { "$it · " }.orEmpty() +
                    if (showChinese) line.zh else line.en
            }
            AlertDialog.Builder(this).setTitle("选择下一幕的答复")
                .setItems(choices.toTypedArray()) { _, i ->
                    commit(current.pickNow(scene.choices[i].id).nextScene(false), resume)
                }.setNegativeButton("取消", null).show()
            return
        }
        if (next === current) {
            toast(if (!forward) "已是第一幕" else "已是最后一幕")
            if (resume && !playing) play()
            return
        }
        commit(next, resume)
    }
    private fun translation(line: Script.Line, key: String, note: Boolean = false): TextView {
        val toggle = text("", 14).apply {
            gravity = Gravity.CENTER_VERTICAL or if (line.target == null) Gravity.START else Gravity.END
            minHeight = px(44)
            setBackgroundResource(android.R.drawable.list_selector_background)
        }
        val body = text(line.zh, 16)
        fun update() {
            val visible = showChinese != translationOverrides.contains(key)
            body.visibility = if (visible) View.VISIBLE else View.GONE
            val label = if (note) "中文" else "译文"
            toggle.text = if (visible) "收起$label  ▴" else "看$label  ▾"
        }
        toggle.setOnClickListener {
            if (!translationOverrides.add(key)) translationOverrides.remove(key)
            update()
            if (body.visibility == View.VISIBLE) body.post {
                if (body.isAttachedToWindow) {
                    val bottom = body.bottom + px(64)
                    if (bottom > scroll.scrollY + scroll.height)
                        scroll.smoothScrollTo(0, minOf(body.top, bottom - scroll.height))
                }
            }
        }
        translationViews.add { update() }
        update()
        return body
    }
    private fun previousLine(line: Script.Line) {
        // Do not include speaker names in word offsets or reuse IDs from the current scene.
        text(line.role, 14).apply {
            setTypeface(null, Typeface.BOLD)
            if (line.target != null) gravity = Gravity.END
        }
        val english = StudyLine(text(line.en, 17), line.en)
        if (selecting) english.handles { lookup(it) }
        else english.gestures({ pauseReading() }, { lookup(it) }) { offset ->
            pauseReading()
            say(line.en, "en-US", english, offset) {}
        }
        val chinese = StudyLine(translation(line, "previous/" + line.id), line.zh)
        chinese.view.setOnLongClickListener {
            pauseReading()
            say(line.zh, "zh-CN", chinese) {}
            true
        }
    }

    private fun showLine(p: Progress, l: Script.Line) {
        val current = p.player.lineId == l.id
        val speaker = if (l.target != null && l.role != "我") "我 · " + l.role else l.role
        val style = p.player.scene.styles[l.id]?.let { " · $it" }.orEmpty()
        val label = text((if (current) "▶  " else "") + speaker + style, 15)
        label.setTypeface(null, Typeface.BOLD)
        if (l.target != null) label.gravity = Gravity.END
        if (blind && l.target == null && !p.revealed.contains(p.player.scene.id + "/" + l.id)) {
            val r = row()
            button("重听", r) { pauseReading(); say(l.en, "en-US") {} }
            button("揭晓原文", r) { commit(p.reveal(l.id), false) }
            return
        }
        val english = StudyLine(text(l.en, 19), l.en)
        lines[l.id to "en-US"] = english
        if (selecting) english.handles { lookup(it) }
        else english.gestures({ pauseReading() }, { lookup(it) }, { seek(l, "en-US", it) })
        val chinese = StudyLine(translation(l, l.id), l.zh)
        lines[l.id to "zh-CN"] = chinese
        chinese.view.setOnLongClickListener { seek(l, "zh-CN", 0); true }
    }
    private fun editPaste(old: StudyEntry? = null, draft: PasteEditor.Draft? = null) {
        if (busy || editor != null) return
        pauseReading()
        selecting = false
        if (old != null) render()
        val initial = draft ?: old?.let { PasteEditor.Draft(it.title, it.source) } ?: PasteEditor.Draft()
        val mode = state?.player?.mode ?: Mode.EN
        val popup = PasteEditor(this, initial) { value ->
            task({
                runCatching {
                    val key = old?.bookKey ?: PastedText.KEY_PREFIX + UUID.randomUUID()
                    val p = if (old != null && old.source == value.source)
                        Progress.restore(key, old.source, old.checkpoint)
                    else Progress.start(key, value.source, mode)
                    val title = value.title.ifBlank { p.player.book.title }
                    val updated = StudyEntry(key, title, value.source, p.save(), position(p), System.currentTimeMillis())
                    if (old == null) dao.insert(updated)
                    else check(dao.editText(key, old.checkpoint, old.title, updated.source, title,
                        updated.checkpoint, updated.position, updated.updated) == 1) {
                        "原文或进度已变动，请重新打开"
                    }
                    updated
                }
            }) { result ->
                result.fold({ saved ->
                    editor?.close()
                    editor = null
                    if (old?.source != saved.source) {
                        visibleScene = null
                        prefs.edit().remove("pause:" + saved.bookKey).remove("screen:" + saved.bookKey).apply()
                    }
                    show(saved, value.readNow)
                }, { error ->
                    editor?.saving(false)
                    toast(error.message ?: "保存失败，请重试")
                })
            }
        }
        editor = popup
        popup.show { if (editor === popup) editor = null }
    }

    private fun pasteLine(line: Script.Line, onlyChinese: Boolean) {
        if (line.en.isNotEmpty()) {
            val heading = line.role == "heading"
            val view = text(line.en, if (heading) 21 else 19).apply {
                setLineSpacing(px(3).toFloat(), 1.08f)
                if (heading) {
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, px(if (line.number == 1) 8 else 22), 0, px(4))
                }
            }
            val english = StudyLine(view, line.en)
            lines[line.id to "en-US"] = english
            if (selecting) english.handles { lookup(it) }
            else english.gestures({ pauseReading() }, { lookup(it) }, { seek(line, "en-US", it) })
        }
        if (line.zh.isEmpty()) return
        val note = if (onlyChinese) text(line.zh, 18) else translation(line, line.id, true)
        val chinese = StudyLine(note, line.zh)
        lines[line.id to "zh-CN"] = chinese
        if (selecting) chinese.handles { lookup(it) }
        else chinese.gestures({ pauseReading() }, { lookup(it) }) { offset ->
            val word = ReadingText.hit(study.English.words(line.zh), offset)
            if (word != null) {
                pauseReading()
                say(word.text(line.zh), "en-US", single = true) {}
            } else seek(line, "zh-CN", 0)
        }
    }

    private fun jumpParagraph(index: Int, resume: Boolean) {
        val p = state ?: return
        if (index !in p.player.scene.lines.indices || busy) return
        pasteFocus = true
        commit(p.paragraph(index), resume)
    }

    private fun pasteContents(p: Progress) {
        pauseReading()
        val paragraphs = p.player.scene.lines
        val labels = paragraphs.map { line ->
            val raw = line.en.ifEmpty { line.zh }.replace('\n', ' ')
            "${line.number}   " + if (raw.length <= 48) raw else raw.take(48) + "…"
        }
        AlertDialog.Builder(this).setTitle("跳到段落")
            .setSingleChoiceItems(labels.toTypedArray(), p.player.paragraphIndex()) { dialog, index ->
                dialog.dismiss()
                jumpParagraph(index, false)
            }
            .setNegativeButton("取消", null).show()
    }

    private fun pasteToolbar(p: Progress) {
        val cursor = p.player
        val info = cursor.book.paste
        val total = cursor.scene.lines.size
        button("剧场", dock) { rememberPosition(); shelf() }
        button("解锁编辑", dock) { entry?.let { editPaste(it) } }
        button("${cursor.paragraphIndex() + 1}/$total", dock) { pasteContents(p) }.apply {
            contentDescription = "跳到段落"
        }
        button(if (compact) "菜单" else "收起", dock) {
            compact = !compact
            prefs.edit().putBoolean("compact", compact).apply()
            toolbar(p)
        }
        playButton = if (cursor.speaking()) {
            button(if (playing) "暂停" else "播放", dock) {
                if (playing) { pauseReading(); render() } else play()
            }
        } else button("重听", dock) { jumpParagraph(0, true) }
        if (compact) return
        val title = TextView(this).apply {
            text = entry?.title.orEmpty()
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTypeface(null, Typeface.BOLD)
            textSize = 16f
        }
        header.addView(title)
        val tools = row(header)
        button(if (selecting) "退出框选" else "框选", tools) {
            pauseReading()
            selecting = !selecting
            render()
        }
        if (info.hasEnglish && info.hasChinese) {
            button(if (showChinese) "隐藏中文" else "显示中文", tools) {
                showChinese = !showChinese
                prefs.edit().putBoolean("showChinese", showChinese).apply()
                translationOverrides.clear()
                translationViews.forEach { it() }
                toolbar(p)
            }
            languageButton(p, tools)
        }
        button(formatSpeed(), tools) { speedDialog() }
        button("声音", tools) { speechSettings() }
        val audio = row(header)
        button(if (auto) "连播" else "手动", audio) {
            auto = !auto
            prefs.edit().putBoolean("auto", auto).apply()
            if (auto) play() else settings()
        }
        button(if (wordByWord) "逐词读" else "自然读", audio) { wordByWord = !wordByWord; settings() }
        button("从头听", audio) { jumpParagraph(0, true) }
        button("帮助", audio) {
            pauseReading()
            AlertDialog.Builder(this).setTitle("粘贴学习")
                .setMessage("轻点英文查词，慢拖或框选查短语。长按英文从该词开始朗读，点底栏段落数字可跳转。\n\n英文模式只读英文段落。中文取自粘贴的原文，可单独展开或统一隐藏。长文按页显示，左右划翻页。\n\n解锁编辑可以修改原文。修改正文后重新锁定会从头开始，取消可保留原文和进度。")
                .setPositiveButton("知道了", null).show()
        }
    }

    private fun languageButton(p: Progress, parent: LinearLayout) {
        val modes = arrayOf("英文", "中文", "英中", "中英")
        button(modes[p.player.mode.ordinal], parent) {
            pauseReading()
            AlertDialog.Builder(this).setTitle("朗读顺序").setItems(modes) { _, i ->
                commit(p.changeMode(Mode.values()[i]), false)
            }.show()
        }
    }

    private fun toolbar(p: Progress) {
        header.removeAllViews()
        dock.removeAllViews()
        dock.visibility = View.VISIBLE
        header.visibility = if (compact) View.GONE else View.VISIBLE
        panel.setPadding(px(18), px(8), px(18), px(72))
        val cursor = p.player
        if (cursor.book.paste != null) {
            pasteToolbar(p)
            return
        }
        fun navButton(title: String, forward: Boolean, enabled: Boolean) {
            button(title, dock) { switchScene(forward, playing) }.apply {
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.4f
            }
        }
        navButton("上一幕", false, p.route.isNotEmpty())
        dock.addView(TextView(this).apply {
            text = p.sceneCounter()
            contentDescription = "当前第 " + cursor.scene.ordinal + " 幕，共 " + cursor.book.scenes.size + " 幕"
            setTextColor(android.graphics.Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 14f
            minimumHeight = px(48)
        }, LinearLayout.LayoutParams(0, -2, 1.15f))
        navButton("下一幕", true, !cursor.scene.end)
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
        button(if (showChinese) "隐藏中文" else "显示中文", top) {
            showChinese = !showChinese
            prefs.edit().putBoolean("showChinese", showChinese).apply()
            translationOverrides.clear()
            translationViews.forEach { it() }
            toolbar(p)
        }
        button("剧场", top) { rememberPosition(); shelf() }
        header.addView(TextView(this).apply {
            text = entry?.title.orEmpty() + " · " + position(p)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val nav = row(header)
        languageButton(p, nav)
        button(formatSpeed(), nav) { speedDialog() }
        button(if (blind) "盲听" else "对照", nav) { blind = !blind; settings() }
        val options = row(header)
        button(if (auto) "连播" else "手动", options) {
            auto = !auto
            prefs.edit().putBoolean("auto", auto).apply()
            if (auto) play() else settings()
        }
        button(if (autoTease) "选挑逗" else "自己选", options) {
            autoTease = !autoTease
            prefs.edit().putBoolean("autoTease", autoTease).apply()
            if (auto && autoTease && cursor.phase == Phase.WAIT) play() else toolbar(p)
        }
        button(if (wordByWord) "逐词读" else "自然读", options) { wordByWord = !wordByWord; settings() }
        if (cursor.speaking()) button("跳过", options) { commit(p.spoken(), false) }
        if (cursor.scene.choices.isNotEmpty()) button("选项", options) {
            pauseReading()
            val first = lines[cursor.scene.choices.first().id to "en-US"]?.view
            if (first != null) scroll.smoothScrollTo(0, (first.top - px(92)).coerceAtLeast(0))
        }
        button("声音", nav) { speechSettings() }
        button("帮助", options) {
            pauseReading()
            AlertDialog.Builder(this).setTitle("查词和播放")
                .setMessage("点「看译文」单独展开，菜单可统一显示或隐藏中文。选项始终可见，切幕前可以改选。上幕对话也可查词。轻点英文同时查有道和发音，慢拖查短语。快速左划下一幕，右划上一幕。连播时依次朗读所有选项，再自动选挑逗或等你选择。可随时点「这样说」提前作答。也可以点框选，再长按文字，拖动手柄后选有道查词。\n\n正常模式长按英文从该词开始播放，未选答复只试听。默认自然读。无词级时间点时按语速估算高亮，可长按校正。点倍速数字调节速度。播放中可锁屏或切到后台，停止朗读请点暂停或退出剧本。")
                .setPositiveButton("知道了", null)
                .setNeutralButton("重选有道入口") { _, _ ->
                    prefs.edit().remove("youdaoEntry").apply()
                    toast("下次查词时将重新检测有道入口")
                }.show()
        }
    }
    private fun settings() {
        pauseReading()
        prefs.edit().putBoolean("auto", auto).putBoolean("blind", blind)
            .putBoolean("wordModeV5", wordByWord).apply()
        render()
    }
    private fun renderPaste(p: Progress) {
        val cursor = p.player
        val index = cursor.paragraphIndex()
        val size = PastedText.PAGE_SIZE
        val start = index / size * size
        val end = minOf(start + size, cursor.scene.lines.size)
        val pageId = entry?.bookKey + "/$start"
        val restoreY = pendingScroll
        // Keep gesture targets and scroll position stable between TTS callbacks on the same page.
        val reuse = visibleScene == pageId && pasteSelecting == selecting && pasteBook === cursor.book
        if (!reuse) {
            page(entry?.title.orEmpty(), pageId)
            pasteBook = cursor.book
            pasteSelecting = selecting
            if (selecting) text("长按英文，拖动手柄后点「有道查词」", 14)
            if (start > 0) button("上一页") { jumpParagraph(start - size, playing) }
            cursor.scene.lines.subList(start, end).forEach { pasteLine(it, !cursor.book.paste.hasEnglish) }
            if (end < cursor.scene.lines.size) button("下一页") { jumpParagraph(end, playing) }
        }
        displayedCheckpoint = entry?.checkpoint
        toolbar(p)
        val current = lines[cursor.lineId to cursor.language()]
        if (!playing && !selecting && cursor.speaking()) {
            marked?.clear()
            marked = current
            val initial = if (cursor.language() == "en-US" && resumeOffset == 0)
                PastedText.speechStart(cursor.scene.find(cursor.lineId)) else resumeOffset
            current?.initial(initial)
        }
        if (restoreY != null) scroll.doOnLayout { view ->
            if (view === scroll) {
                pendingScroll = null
                scroll.scrollTo(0, restoreY)
            }
        } else if (!selecting && current != null && (pasteFocus || !reuse || playing)) {
            val view = current.view.takeIf { it.visibility == View.VISIBLE }
                ?: lines[cursor.lineId to "en-US"]?.view
            val offset = if (view === current.view) resumeOffset else 0
            view?.post {
                if (view.isAttachedToWindow && state === p && view.visibility == View.VISIBLE)
                    revealWord(view, offset)
            }
        }
        pasteFocus = false
    }

    private fun render() {
        if (!active || isFinishing || isDestroyed) return
        val p = state ?: return
        val cursor = p.player
        val restoreY = pendingScroll
        if (cursor.book.paste != null) {
            renderPaste(p)
            return
        }
        page(entry?.title.orEmpty(), cursor.scene.id)
        toolbar(p)
        if (selecting) text("长按英文，拖动手柄后点「有道查词」", 14)

        if (!blind) p.previousExchange().forEach { previousLine(it) }
        cursor.scene.lines.forEach { showLine(p, it) }
        val chosen = cursor.selected()
        if (cursor.scene.choices.isNotEmpty()) {
            val prompt = text((cursor.book.hero ?: "我") + " · 选择一句回应", 16)
            if (restoreY == null && !selecting && cursor.phase == Phase.WAIT) prompt.post {
                if (prompt.isAttachedToWindow) scroll.scrollTo(0, (prompt.top - px(112)).coerceAtLeast(0))
            }
            cursor.scene.choices.forEachIndexed { i, option ->
                showLine(p, option)
                val selected = option === chosen
                val label = cursor.scene.styles[option.id] ?: "答复 " + (i + 1)
                button((if (selected) "✓ 已选 · " else "这样说 · ") + label) {
                    commit(p.pickNow(option.id), auto)
                }
                if (selected) cursor.scene.reactions[option.id]?.let { showLine(p, it) }
                if (cursor.lineId == option.id && (cursor.phase == Phase.OPTION || cursor.phase == Phase.REPLY)) {
                    val anchor = lines[option.id to "en-US"]?.view
                    if (restoreY == null && anchor != null && !selecting && resumeOffset == 0)
                        anchor.post {
                            if (anchor.isAttachedToWindow) scroll.scrollTo(0, (anchor.top - px(100)).coerceAtLeast(0))
                        }
                }
            }
        }
        if (cursor.phase == Phase.END) text("本条路线已结束，可返回上一幕重新选择。")
        if (restoreY != null) scroll.doOnLayout { view ->
            if (view === scroll) {
                pendingScroll = null
                scroll.scrollTo(0, restoreY)
            }
        }
        if (!playing && cursor.speaking() && !selecting) {
            lines[cursor.lineId to cursor.language()]?.initial(resumeOffset)
        }
    }
}
