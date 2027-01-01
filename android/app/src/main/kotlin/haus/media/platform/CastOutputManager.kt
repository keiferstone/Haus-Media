package haus.media.platform

import android.app.Application
import android.net.wifi.WifiManager
import androidx.compose.runtime.*
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.RendererDiscoverer
import org.videolan.libvlc.RendererItem

internal class CastOutputManager(
    private val application: Application,
) {
    private val lazyLibVlc = lazy { LibVLC(application) }
    val libVlcEngine get() = lazyLibVlc.value
    private var rendererDiscoverer: RendererDiscoverer? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    var selectedRenderer by mutableStateOf<RendererItem?>(null)
        private set
    val discoveredDevices = mutableStateListOf<RendererItem>()
    var hasDiscoveryFailed by mutableStateOf(false)
        private set

    fun startDiscovery() {
        hasDiscoveryFailed = false
        try {
            multicastLock = application.getSystemService(WifiManager::class.java)?.createMulticastLock("HausCast")
            multicastLock?.acquire()
            val discoverer = RendererDiscoverer(libVlcEngine, "microdns_renderer")
            rendererDiscoverer = discoverer
            discoverer.setEventListener { event ->
                if (rendererDiscoverer !== discoverer) return@setEventListener
                val rendererItem = event.item ?: return@setEventListener
                if (!rendererItem.type.equals("chromecast", ignoreCase = true)) return@setEventListener
                when (event.type) {
                    RendererDiscoverer.Event.ItemAdded ->
                        if (rendererItem !in discoveredDevices) discoveredDevices.add(rendererItem)
                    RendererDiscoverer.Event.ItemDeleted -> discoveredDevices.remove(rendererItem)
                }
            }
            if (!discoverer.start()) {
                rendererDiscoverer = null
                discoverer.release()
                hasDiscoveryFailed = true
            }
        } catch (_: RuntimeException) {
            hasDiscoveryFailed = true
        }
        if (hasDiscoveryFailed) stopDiscovery()
    }

    fun selectRenderer(rendererItem: RendererItem?): Boolean {
        if (rendererItem != null && !rendererItem.retain()) return false
        selectedRenderer?.release()
        selectedRenderer = rendererItem
        return true
    }

    fun stopDiscovery() {
        discoveredDevices.clear()
        val previousDiscoverer = rendererDiscoverer
        rendererDiscoverer = null
        previousDiscoverer?.stop()
        multicastLock?.let { lock -> if (lock.isHeld) lock.release() }
        multicastLock = null
    }

    fun release() {
        stopDiscovery()
        selectRenderer(null)
        if (lazyLibVlc.isInitialized()) libVlcEngine.release()
    }
}
