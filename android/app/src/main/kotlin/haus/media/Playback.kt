package haus.media

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

internal class Playback(
    val model: HausModel,
    val title: Title,
    private val uri: Uri,
    private val base: String,
) {
    val app: Application get() = model.getApplication()
    private val vlc = MediaPlayer(model.cast.engine)
    val casting = model.cast.selected != null
    val video = !casting && !title.audio
    var ready by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var visible by mutableStateOf(true)
    var duration by mutableLongStateOf(0L)
    var position by mutableLongStateOf(title.position)
    var seekable by mutableStateOf(false)
    var dragging by mutableStateOf<Long?>(null)
    var closed = false
        private set
    private var attached = false
    private var started = false
    private var ticker: Job? = null
    private var lastInteraction = 0L
    private var lastSave = 0L
    private var seekUntil = 0L
    private var version = title.version
    private var conflict = false
    private var dirty = false

    fun open(layout: VLCVideoLayout? = null) {
        if (closed) return
        if (video && layout != null && !attached) {
            vlc.attachViews(layout, null, true, false)
            attached = true
        }
        if (started) return
        started = true
        vlc.setEventListener { event ->
            if (!closed) {
                when (event.type) {
                    MediaPlayer.Event.Playing -> {
                        paused = false
                        reveal()
                        if (!ready) {
                            ready = true
                            lastSave = SystemClock.elapsedRealtime()
                            seekUntil = lastSave + 1500
                            ticker =
                                model.viewModelScope.launch {
                                    while (isActive && !closed) {
                                        duration = vlc.length.coerceAtLeast(0)
                                        seekable = duration > 0 && vlc.isSeekable
                                        current()
                                        val now = SystemClock.elapsedRealtime()
                                        if (!paused && vlc.isPlaying) {
                                            dirty = true
                                            if (now - lastSave >= 5000) save(position)
                                            if (video && dragging == null && now - lastInteraction > 4000) visible = false
                                        }
                                        delay(500)
                                    }
                                }
                        }
                        CastService.update(this)
                    }
                    MediaPlayer.Event.Paused -> {
                        if (!paused) save(current())
                        paused = true
                        reveal()
                        CastService.update(this)
                    }
                    MediaPlayer.Event.EndReached -> {
                        if (ready) save(0)
                        model.closePlayer()
                    }
                    MediaPlayer.Event.EncounteredError -> fail()
                }
            }
        }
        if (casting && vlc.setRenderer(model.cast.selected) != 0) return fail()
        val media = Media(model.cast.engine, uri)
        if (casting) media.addOption(":no-sout-chromecast-show-perf-warning")
        media.setHWDecoderEnabled(true, false)
        if (position > 0) media.addOption(":start-time=" + position / 1000.0)
        vlc.play(media)
        if (casting) CastService.start(this)
    }

    private fun fail() {
        if (casting) model.cast.select(null)
        model.notifyUser(
            if (casting) "Cast failed. Check the receiver and Wi-Fi." else "VLC could not play this file. Check your connection or format.",
        )
        model.closePlayer()
    }

    fun detach() {
        if (attached) {
            vlc.detachViews()
            attached = false
        }
    }

    private fun current(): Long {
        if (!paused && SystemClock.elapsedRealtime() >= seekUntil) {
            val time = vlc.time
            if (time >= 0) position = time
        }
        return position
    }

    fun reveal() {
        visible = true
        lastInteraction = SystemClock.elapsedRealtime()
    }

    fun toggle() {
        if (!ready || closed) return
        if (paused) {
            paused = false
            vlc.play()
        } else {
            val time = current()
            paused = true
            vlc.pause()
            save(time)
        }
        reveal()
    }

    fun jump(target: Long) {
        if (!seekable || closed || duration <= 0) return
        val time = target.coerceIn(0, duration - 1)
        if (vlc.setTime(time) < 0) return
        position = time
        seekUntil = SystemClock.elapsedRealtime() + 1200
        CastService.update(this)
        save(time)
        reveal()
    }

    fun key(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> return false
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (down) jump(position + 30000)
            KeyEvent.KEYCODE_MEDIA_REWIND -> if (down) jump(position - 10000)
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (down && paused) toggle()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (down && !paused) toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> if (down && event.repeatCount == 0) toggle()
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (visible) {
                    reveal()
                    return false
                }
                if (down) toggle()
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (visible) {
                    reveal()
                    return false
                }
                if (down) jump(position + if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10000 else 30000)
            }
            else -> {
                if (down) reveal()
                return false
            }
        }
        return true
    }

    private fun save(value: Long) {
        val length = duration
        if (length <= 0) return
        dirty = false
        lastSave = SystemClock.elapsedRealtime()
        progressScope.launch {
            if (conflict) return@launch
            try {
                version = model.library.save(base, title.id, value.coerceIn(0, length), length, version)
            } catch (_: ConcurrentModificationException) {
                conflict = true
                model.notifyUser("Another device changed progress. Reopen this title to sync.")
            } catch (_: Exception) {
                model.notifyUser("Progress could not be saved.")
            }
        }
    }

    fun close() {
        if (closed) return
        if (dirty && !paused) save(current())
        closed = true
        ticker?.cancel()
        CastService.stop(this)
        vlc.setEventListener(null)
        detach()
        vlc.stop()
        vlc.release()
    }
}
