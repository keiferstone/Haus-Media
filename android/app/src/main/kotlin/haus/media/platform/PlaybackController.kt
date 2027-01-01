package haus.media.platform

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.lifecycle.viewModelScope
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.data.progressWriteScope
import haus.media.model.Title
import kotlinx.coroutines.*
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import kotlin.time.Duration.Companion.milliseconds

internal class PlaybackController(
    val viewModel: HausAndroidViewModel,
    val title: Title,
    private val mediaUri: Uri,
    private val libraryEndpoint: String,
) {
    val application: Application get() = viewModel.getApplication()
    private val mediaPlayer = MediaPlayer(viewModel.castOutputManager.libVlcEngine)
    val isCasting = viewModel.castOutputManager.selectedRenderer != null
    val isVideo = !isCasting && !title.isAudio
    var isReady by mutableStateOf(false)
    var isPaused by mutableStateOf(false)
    var areControlsVisible by mutableStateOf(true)
    var durationMillis by mutableLongStateOf(0L)
    var positionMillis by mutableLongStateOf(title.position)
    var isSeekable by mutableStateOf(false)
    var draggingPositionMillis by mutableStateOf<Long?>(null)
    var isClosed = false
        private set
    private var isSurfaceAttached = false
    private var hasStarted = false
    private var tickerJob: Job? = null
    private var lastInteractionMillis = 0L
    private var lastSaveMillis = 0L
    private var ignoreSeekReadsUntilMillis = 0L
    private var progressVersion = title.version
    private var hasProgressConflict = false
    private var hasUnsavedProgress = false

    fun openMedia(videoLayout: VLCVideoLayout? = null) {
        if (isClosed) return
        if (isVideo && videoLayout != null && !isSurfaceAttached) {
            mediaPlayer.attachViews(videoLayout, null, true, false)
            isSurfaceAttached = true
        }
        if (hasStarted) return
        hasStarted = true
        mediaPlayer.setEventListener { event ->
            if (!isClosed) {
                when (event.type) {
                    MediaPlayer.Event.Playing -> {
                        isPaused = false
                        revealControls()
                        if (!isReady) {
                            isReady = true
                            lastSaveMillis = SystemClock.elapsedRealtime()
                            ignoreSeekReadsUntilMillis = lastSaveMillis + 1500
                            tickerJob =
                                viewModel.viewModelScope.launch {
                                    while (isActive && !isClosed) {
                                        durationMillis = mediaPlayer.length.coerceAtLeast(0)
                                        isSeekable = durationMillis > 0 && mediaPlayer.isSeekable
                                        readCurrentPositionMillis()
                                        val nowMillis = SystemClock.elapsedRealtime()
                                        if (!isPaused && mediaPlayer.isPlaying) {
                                            hasUnsavedProgress = true
                                            if (nowMillis - lastSaveMillis >= 5000) saveProgress(positionMillis)
                                            if (isVideo && draggingPositionMillis == null && nowMillis - lastInteractionMillis > 4000) {
                                                areControlsVisible = false
                                            }
                                        }
                                        delay(500.milliseconds)
                                    }
                                }
                        }
                        CastService.update(this)
                    }
                    MediaPlayer.Event.Paused -> {
                        if (!isPaused) saveProgress(readCurrentPositionMillis())
                        isPaused = true
                        revealControls()
                        CastService.update(this)
                    }
                    MediaPlayer.Event.EndReached -> {
                        if (isReady) saveProgress(0)
                        viewModel.closePlayer()
                    }
                    MediaPlayer.Event.EncounteredError -> handlePlaybackFailure()
                }
            }
        }
        if (isCasting && mediaPlayer.setRenderer(viewModel.castOutputManager.selectedRenderer) != 0) {
            return handlePlaybackFailure()
        }
        val media = Media(viewModel.castOutputManager.libVlcEngine, mediaUri)
        if (isCasting) media.addOption(":no-sout-chromecast-show-perf-warning")
        media.setHWDecoderEnabled(true, false)
        if (positionMillis > 0) media.addOption(":start-time=" + positionMillis / 1000.0)
        mediaPlayer.play(media)
        if (isCasting) CastService.start(this)
    }

    private fun handlePlaybackFailure() {
        if (isCasting) viewModel.castOutputManager.selectRenderer(null)
        viewModel.notifyUser(
            application.getString(if (isCasting) R.string.cast_failed else R.string.player_open_failed),
        )
        viewModel.closePlayer()
    }

    fun detachVideoSurface() {
        if (isSurfaceAttached) {
            mediaPlayer.detachViews()
            isSurfaceAttached = false
        }
    }

    private fun readCurrentPositionMillis(): Long {
        if (!isPaused && SystemClock.elapsedRealtime() >= ignoreSeekReadsUntilMillis) {
            val reportedTimeMillis = mediaPlayer.time
            if (reportedTimeMillis >= 0) positionMillis = reportedTimeMillis
        }
        return positionMillis
    }

    fun revealControls() {
        areControlsVisible = true
        lastInteractionMillis = SystemClock.elapsedRealtime()
    }

    fun togglePlayPause() {
        if (!isReady || isClosed) return
        if (isPaused) {
            isPaused = false
            mediaPlayer.play()
        } else {
            val currentPositionMillis = readCurrentPositionMillis()
            isPaused = true
            mediaPlayer.pause()
            saveProgress(currentPositionMillis)
        }
        revealControls()
    }

    fun seekTo(targetPositionMillis: Long) {
        if (!isSeekable || isClosed || durationMillis <= 0) return
        val clampedPositionMillis = targetPositionMillis.coerceIn(0, durationMillis - 1)
        if (mediaPlayer.setTime(clampedPositionMillis) < 0) return
        positionMillis = clampedPositionMillis
        ignoreSeekReadsUntilMillis = SystemClock.elapsedRealtime() + 1200
        CastService.update(this)
        saveProgress(clampedPositionMillis)
        revealControls()
    }

    fun handleKeyEvent(keyEvent: KeyEvent): Boolean {
        val isKeyDown = keyEvent.action == KeyEvent.ACTION_DOWN
        when (keyEvent.keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> return false
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (isKeyDown) seekTo(positionMillis + 30000)
            KeyEvent.KEYCODE_MEDIA_REWIND -> if (isKeyDown) seekTo(positionMillis - 10000)
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (isKeyDown && isPaused) togglePlayPause()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (isKeyDown && !isPaused) togglePlayPause()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                if (isKeyDown && keyEvent.repeatCount == 0) togglePlayPause()
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (areControlsVisible || !isReady) {
                    revealControls()
                    return false
                }
                if (isKeyDown) togglePlayPause()
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (areControlsVisible || !isReady) {
                    revealControls()
                    return false
                }
                if (isKeyDown) {
                    val deltaMillis = if (keyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10000 else 30000
                    seekTo(positionMillis + deltaMillis)
                }
            }
            else -> {
                if (isKeyDown) revealControls()
                return false
            }
        }
        return true
    }

    private fun saveProgress(targetPositionMillis: Long) {
        val currentDurationMillis = durationMillis
        if (currentDurationMillis <= 0) return
        hasUnsavedProgress = false
        lastSaveMillis = SystemClock.elapsedRealtime()
        progressWriteScope.launch {
            if (hasProgressConflict) return@launch
            try {
                progressVersion =
                    viewModel.libraryRepository.saveProgress(
                        libraryEndpoint = libraryEndpoint,
                        titleId = title.id,
                        position = targetPositionMillis.coerceIn(0, currentDurationMillis),
                        duration = currentDurationMillis,
                        version = progressVersion,
                    )
            } catch (_: ConcurrentModificationException) {
                hasProgressConflict = true
                viewModel.notifyUser(application.getString(R.string.player_progress_conflict))
            } catch (_: Exception) {
                viewModel.notifyUser(application.getString(R.string.player_progress_save_failed))
            }
        }
    }

    fun close() {
        if (isClosed) return
        if (hasUnsavedProgress && !isPaused) saveProgress(readCurrentPositionMillis())
        isClosed = true
        tickerJob?.cancel()
        CastService.stop(this)
        mediaPlayer.setEventListener(null)
        detachVideoSurface()
        mediaPlayer.stop()
        mediaPlayer.release()
    }
}
