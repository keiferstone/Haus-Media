package haus.media

import android.app.Application
import android.net.wifi.WifiManager
import androidx.compose.runtime.*
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.RendererDiscoverer
import org.videolan.libvlc.RendererItem

internal class Outputs(
    private val app: Application,
) {
    private val vlc = lazy { LibVLC(app) }
    val engine get() = vlc.value
    private var scan: RendererDiscoverer? = null
    private var lock: WifiManager.MulticastLock? = null
    var selected by mutableStateOf<RendererItem?>(null)
        private set
    val devices = mutableStateListOf<RendererItem>()
    var failed by mutableStateOf(false)
        private set

    fun start() {
        failed = false
        try {
            lock = app.getSystemService(WifiManager::class.java)?.createMulticastLock("HausCast")
            lock?.acquire()
            val discoverer = RendererDiscoverer(engine, "microdns_renderer")
            scan = discoverer
            discoverer.setEventListener { event ->
                if (scan !== discoverer) return@setEventListener
                val item = event.item ?: return@setEventListener
                if (!item.type.equals("chromecast", ignoreCase = true)) return@setEventListener
                when (event.type) {
                    RendererDiscoverer.Event.ItemAdded -> if (item !in devices) devices.add(item)
                    RendererDiscoverer.Event.ItemDeleted -> devices.remove(item)
                }
            }
            if (!discoverer.start()) {
                scan = null
                discoverer.release()
                failed = true
            }
        } catch (_: RuntimeException) {
            failed = true
        }
        if (failed) stop()
    }

    fun select(item: RendererItem?): Boolean {
        if (item != null && !item.retain()) return false
        selected?.release()
        selected = item
        return true
    }

    fun stop() {
        devices.clear()
        val old = scan
        scan = null
        old?.stop()
        lock?.let { if (it.isHeld) it.release() }
        lock = null
    }

    fun release() {
        stop()
        select(null)
        if (vlc.isInitialized()) engine.release()
    }
}
