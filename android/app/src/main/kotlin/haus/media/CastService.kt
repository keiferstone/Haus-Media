package haus.media

import android.app.*
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.PowerManager
import java.lang.ref.WeakReference

internal class CastService : Service() {
    companion object {
        private const val CHANNEL = "casting"
        private var current = WeakReference<Playback>(null)
        private var service: CastService? = null

        fun start(p: Playback) {
            current = WeakReference(p)
            try {
                p.app.startForegroundService(Intent(p.app, CastService::class.java))
            } catch (_: RuntimeException) {
                current.clear()
                p.model.notifyUser("Background playback unavailable. Keep Haus Media open.")
            }
        }

        fun running(p: Playback) = current.get() === p

        fun stop(p: Playback) {
            if (!running(p)) return
            current.clear()
            p.app.stopService(Intent(p.app, CastService::class.java))
        }

        fun update(p: Playback) {
            if (running(p)) service?.publish(p)
        }
    }

    private lateinit var session: MediaSession
    private lateinit var wake: PowerManager.WakeLock

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(CHANNEL, "Casting", NotificationManager.IMPORTANCE_LOW),
        )
        wake =
            getSystemService(PowerManager::class.java)!!
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "haus.media:cast")
        wake.setReferenceCounted(false)
        session = MediaSession(this, "Haus Media")
        session.setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() {
                    current.get()?.takeIf { it.paused }?.toggle()
                }

                override fun onPause() {
                    current.get()?.takeUnless { it.paused }?.toggle()
                }

                override fun onStop() = end()

                override fun onSeekTo(pos: Long) {
                    current.get()?.jump(pos)
                }
            },
        )
        session.isActive = true
        service = this
    }

    private fun end() {
        val p = current.get()
        if (p != null && !p.closed && p.model.player === p) p.model.closePlayer() else stopSelf()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val p = current.get()
        when {
            p == null || p.closed -> stopSelf()
            intent?.action == "stop" -> end()
            intent?.action == "toggle" -> p.toggle()
            else -> publish(p)
        }
        return START_NOT_STICKY
    }

    private fun command(action: String) =
        PendingIntent.getService(
            this,
            0,
            Intent(this, CastService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE,
        )

    @Suppress("DEPRECATION")
    private fun publish(p: Playback) {
        if (!p.paused && !wake.isHeld) wake.acquire()
        if (p.paused && wake.isHeld) wake.release()
        session.setMetadata(
            MediaMetadata
                .Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, p.title.name)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, p.duration)
                .build(),
        )
        val state =
            when {
                !p.ready -> PlaybackState.STATE_BUFFERING
                p.paused -> PlaybackState.STATE_PAUSED
                else -> PlaybackState.STATE_PLAYING
            }
        val actions =
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                (if (p.duration > 0) PlaybackState.ACTION_SEEK_TO else 0L)
        session.setPlaybackState(
            PlaybackState
                .Builder()
                .setActions(actions)
                .setState(state, p.position, if (p.paused) 0f else 1f)
                .build(),
        )
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, Main::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        session.setSessionActivity(open)
        val notification =
            Notification
                .Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_cast_connected)
                .setContentTitle(p.title.name)
                .setContentText("Casting · Haus Media")
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
                .addAction(
                    if (p.paused) R.drawable.ic_play_arrow else R.drawable.ic_pause,
                    if (p.paused) "Play" else "Pause",
                    command("toggle"),
                ).addAction(R.drawable.ic_close, "Stop", command("stop"))
                .build()
        startForeground(81, notification)
    }

    override fun onTaskRemoved(rootIntent: Intent?) = end()

    override fun onDestroy() {
        if (service === this) service = null
        if (wake.isHeld) wake.release()
        session.release()
        super.onDestroy()
    }
}
