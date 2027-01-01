package haus.media.platform

import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.PowerManager
import haus.media.R
import haus.media.app.MainComponentActivity
import java.lang.ref.WeakReference

internal class CastService : Service() {
    companion object {
        private const val CHANNEL_ID = "casting"
        private var currentPlaybackRef = WeakReference<PlaybackController>(null)
        private var activeService: CastService? = null

        fun start(playback: PlaybackController) {
            currentPlaybackRef = WeakReference(playback)
            try {
                playback.application.startForegroundService(Intent(playback.application, CastService::class.java))
            } catch (_: RuntimeException) {
                currentPlaybackRef.clear()
                playback.viewModel.notifyUser(playback.application.getString(R.string.cast_background_unavailable))
            }
        }

        fun isRunning(playback: PlaybackController) = currentPlaybackRef.get() === playback

        fun stop(playback: PlaybackController) {
            if (!isRunning(playback)) return
            currentPlaybackRef.clear()
            playback.application.stopService(Intent(playback.application, CastService::class.java))
        }

        fun update(playback: PlaybackController) {
            if (isRunning(playback)) activeService?.publishNotification(playback)
        }
    }

    private lateinit var mediaSession: MediaSession
    private lateinit var wakeLock: PowerManager.WakeLock

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.cast_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        wakeLock =
            getSystemService(PowerManager::class.java)!!
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "haus.media:cast")
        wakeLock.setReferenceCounted(false)
        mediaSession = MediaSession(this, getString(R.string.app_name))
        mediaSession.setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() {
                    currentPlaybackRef.get()?.takeIf { it.isPaused }?.togglePlayPause()
                }

                override fun onPause() {
                    currentPlaybackRef.get()?.takeUnless { it.isPaused }?.togglePlayPause()
                }

                override fun onStop() = endPlayback()

                override fun onSeekTo(positionMillis: Long) {
                    currentPlaybackRef.get()?.seekTo(positionMillis)
                }
            },
        )
        mediaSession.isActive = true
        activeService = this
    }

    private fun endPlayback() {
        val playback = currentPlaybackRef.get()
        if (playback != null && !playback.isClosed && playback.viewModel.activePlayback === playback) {
            playback.viewModel.closePlayer()
        } else {
            stopSelf()
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val playback = currentPlaybackRef.get()
        when {
            playback == null || playback.isClosed -> stopSelf()
            intent?.action == "stop" -> endPlayback()
            intent?.action == "toggle" -> playback.togglePlayPause()
            else -> publishNotification(playback)
        }
        return START_NOT_STICKY
    }

    private fun createServiceCommand(action: String) =
        PendingIntent.getService(
            this,
            0,
            Intent(this, CastService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE,
        )

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun publishNotification(playback: PlaybackController) {
        if (!playback.isPaused && !wakeLock.isHeld) wakeLock.acquire()
        if (playback.isPaused && wakeLock.isHeld) wakeLock.release()
        mediaSession.setMetadata(
            MediaMetadata
                .Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, playback.title.name)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, playback.durationMillis)
                .build(),
        )
        val playbackState =
            when {
                !playback.isReady -> PlaybackState.STATE_BUFFERING
                playback.isPaused -> PlaybackState.STATE_PAUSED
                else -> PlaybackState.STATE_PLAYING
            }
        val supportedActions =
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                (if (playback.durationMillis > 0) PlaybackState.ACTION_SEEK_TO else 0L)
        mediaSession.setPlaybackState(
            PlaybackState
                .Builder()
                .setActions(supportedActions)
                .setState(playbackState, playback.positionMillis, if (playback.isPaused) 0f else 1f)
                .build(),
        )
        val openAppIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainComponentActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        mediaSession.setSessionActivity(openAppIntent)
        val notification =
            Notification
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_cast_connected)
                .setContentTitle(playback.title.name)
                .setContentText(getString(R.string.cast_notification_text))
                .setContentIntent(openAppIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setStyle(Notification.MediaStyle().setMediaSession(mediaSession.sessionToken).setShowActionsInCompactView(0, 1))
                .addAction(
                    if (playback.isPaused) R.drawable.ic_play_arrow else R.drawable.ic_pause,
                    getString(if (playback.isPaused) R.string.action_play else R.string.action_pause),
                    createServiceCommand("toggle"),
                ).addAction(R.drawable.ic_close, getString(R.string.cast_stop), createServiceCommand("stop"))
                .build()
        startForeground(81, notification)
    }

    override fun onTaskRemoved(rootIntent: Intent?) = endPlayback()

    override fun onDestroy() {
        if (activeService === this) activeService = null
        if (wakeLock.isHeld) wakeLock.release()
        mediaSession.release()
        super.onDestroy()
    }
}
