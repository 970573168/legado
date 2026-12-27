package io.legado.app.study

import android.app.*
import android.content.*
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*
import java.lang.ref.WeakReference

/** Owns the foreground lifetime, media controls and CPU wake lock for a theater session.
 * All session transitions run on the main thread. Never restart a book unsolicited. */
class StudyPlaybackService : Service() {
    companion object {
        private const val CHANNEL = "english_theater_audio"
        private const val ID = 521054
        private const val TOGGLE = "study.toggle"
        private const val STOP = "study.stop"
        private var owner = WeakReference<StudyActivity>(null)
        private var service: StudyPlaybackService? = null
        private var label = ""
        private var speed = 1f
        fun owns(host: StudyActivity) = owner.get() === host

        fun begin(host: StudyActivity, title: String, rate: Float): Boolean {
            val same = owns(host)
            if (!same) owner.get()?.mediaStop()
            owner = WeakReference(host)
            label = title
            speed = rate
            if (same) {
                service?.update(true)
                return true
            }
            return runCatching {
                val intent = Intent(host, StudyPlaybackService::class.java)
                val started = if (Build.VERSION.SDK_INT >= 26) host.startForegroundService(intent)
                    else host.startService(intent)
                checkNotNull(started)
                true
            }.getOrElse {
                owner.clear()
                false
            }
        }
        fun end(host: StudyActivity) {
            if (!owns(host)) return
            owner.clear()
            service?.finishSession()
        }
    }

    private lateinit var session: MediaSession
    private lateinit var cpu: PowerManager.WakeLock
    private val handler = Handler(Looper.getMainLooper())
    private var paused = false
    private var published = ""
    private val expire = Runnable { stopPlayback() }
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pausePlayback()
        }
    }

    override fun onCreate() {
        super.onCreate()
        service = this
        if (Build.VERSION.SDK_INT >= 26) {
            checkNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(
                NotificationChannel(CHANNEL, "英语剧场朗读", NotificationManager.IMPORTANCE_LOW)
            )
        }
        cpu = checkNotNull(getSystemService(PowerManager::class.java))
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "legado:theater")
        cpu.setReferenceCounted(false)
        session = MediaSession(this, "EnglishTheater")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { if (paused) resumePlayback() }
            override fun onPause() = pausePlayback()
            override fun onStop() = stopPlayback()
        })
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(unplugged, filter)
    }

    private fun control(action: String): PendingIntent =
        PendingIntent.getService(this, 0, Intent(this, StudyPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    @Suppress("DEPRECATION")
    private fun notification(): Notification {
        val open = Intent(this, StudyActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val content = PendingIntent.getActivity(this, ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val icon = if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(label.ifBlank { "英语剧场" })
            .setContentText(if (paused) "已暂停" else "正在朗读 · ${speed}×")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(content).setOnlyAlertOnce(true).setOngoing(!paused)
            .setDeleteIntent(control(STOP))
            .addAction(icon, if (paused) "继续" else "暂停", control(TOGGLE))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", control(STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1)).build()
    }

    private fun update(running: Boolean) {
        paused = !running
        handler.removeCallbacks(expire)
        if (running) {
            // Renewal on every line also bounds a stalled TTS engine.
            cpu.acquire(16 * 60_000L)
            handler.postDelayed(expire, 15 * 60_000L)
        } else {
            if (cpu.isHeld) cpu.release()
            handler.postDelayed(expire, 2 * 60_000L)
        }
        val key = "$label/$paused/$speed"
        if (key == published) return
        published = key
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, label)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "英语剧场").build())
        session.setPlaybackState(PlaybackState.Builder().setActions(
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_PLAY_PAUSE)
            .setState(if (running) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (running) speed else 0f).build())
        session.isActive = true
        startForeground(ID, notification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (owner.get() == null) {
            startForeground(ID, notification())
            finishSession()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            TOGGLE -> if (paused) resumePlayback() else pausePlayback()
            STOP -> stopPlayback()
            else -> update(true)
        }
        return START_NOT_STICKY
    }
    private fun pausePlayback() {
        if (paused) return
        owner.get()?.mediaPause() ?: return finishSession()
        update(false)
    }
    private fun resumePlayback() {
        val host = owner.get() ?: return finishSession()
        host.mediaResume()
    }
    private fun stopPlayback() {
        owner.get()?.mediaStop() ?: finishSession()
    }
    private fun finishSession() {
        handler.removeCallbacks(expire)
        if (cpu.isHeld) cpu.release()
        session.isActive = false
        published = ""
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (cpu.isHeld) cpu.release()
        unregisterReceiver(unplugged)
        session.release()
        if (service === this) service = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?) = null
}
