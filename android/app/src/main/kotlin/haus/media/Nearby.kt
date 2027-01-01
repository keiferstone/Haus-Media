package haus.media

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class Server(
    val label: String,
    val address: String,
)

internal data class Discovery(
    val servers: List<Server> = emptyList(),
    val status: Int = R.string.servers_searching,
)

// API 26 supports only one outstanding resolve. Keep all callbacks on the main looper.
@Suppress("DEPRECATION")
internal fun discover(context: Context) =
    callbackFlow {
        val manager = context.getSystemService(NsdManager::class.java)!!
        val main = Handler(Looper.getMainLooper())
        val found = mutableMapOf<String, NsdServiceInfo>()
        val resolved = linkedMapOf<String, Server>()
        val queue = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        var empty = R.string.servers_searching

        fun publish() {
            trySend(Discovery(resolved.values.toList(), if (resolved.isEmpty()) empty else R.string.servers_nearby))
        }

        fun next() {
            if (!isActive || resolving) return
            val info = queue.removeFirstOrNull() ?: return
            val name = info.serviceName
            resolving = true
            val listener =
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(
                        service: NsdServiceInfo,
                        code: Int,
                    ) = finish(null)

                    override fun onServiceResolved(service: NsdServiceInfo) = finish(service)

                    private fun finish(service: NsdServiceInfo?) {
                        main.post {
                            resolving = false
                            if (!isActive) return@post
                            if (found[name] === info) {
                                val ip = service?.host
                                val port = service?.port ?: 0
                                if (ip != null && ip.address.size == 4 && ip.isSiteLocalAddress && port in 1..65535) {
                                    val label = name.removePrefix("Haus-").removeSuffix("-$port").ifBlank { name }
                                    resolved[name] = Server(label, "${ip.hostAddress}:$port")
                                } else {
                                    found.remove(name)
                                }
                                publish()
                            }
                            next()
                        }
                    }
                }
            try {
                manager.resolveService(info, listener)
            } catch (_: RuntimeException) {
                listener.onResolveFailed(info, 0)
            }
        }

        val scan =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) {}

                override fun onDiscoveryStopped(type: String) {}

                override fun onStopDiscoveryFailed(
                    type: String,
                    code: Int,
                ) {}

                override fun onStartDiscoveryFailed(
                    type: String,
                    code: Int,
                ) {
                    trySend(Discovery(status = R.string.servers_unavailable))
                    close()
                }

                override fun onServiceFound(info: NsdServiceInfo) {
                    main.post {
                        val name = info.serviceName
                        if (!isActive || found.size >= 32 || name in found || !name.matches(Regex("[a-zA-Z0-9-]{1,63}"))) return@post
                        found[name] = info
                        queue.add(info)
                        next()
                    }
                }

                override fun onServiceLost(info: NsdServiceInfo) {
                    main.post {
                        found.remove(info.serviceName)?.let { queue.remove(it) }
                        resolved.remove(info.serviceName)
                        publish()
                    }
                }
            }
        publish()
        val timeout =
            launch {
                delay(7000)
                empty = R.string.servers_empty
                publish()
            }
        try {
            manager.discoverServices("_hausmedia._tcp.", NsdManager.PROTOCOL_DNS_SD, scan)
        } catch (
            _: RuntimeException,
        ) {
            scan.onStartDiscoveryFailed("", 0)
        }
        awaitClose {
            timeout.cancel()
            runCatching { manager.stopServiceDiscovery(scan) }
        }
    }
