package haus.media.platform

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import haus.media.R
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

internal data class Server(
    val label: String,
    val address: String,
)

internal data class DiscoveryState(
    val servers: List<Server> = emptyList(),
    val statusStringResId: Int = R.string.servers_searching,
)

// API 26 supports only one outstanding resolve. Keep all callbacks on the main looper.
@Suppress("DEPRECATION")
internal fun discoverNearbyServers(context: Context) =
    callbackFlow {
        val nsdManager = context.getSystemService(NsdManager::class.java)!!
        val mainHandler = Handler(Looper.getMainLooper())
        val discoveredServices = mutableMapOf<String, NsdServiceInfo>()
        val resolvedServers = linkedMapOf<String, Server>()
        val pendingResolveQueue = ArrayDeque<NsdServiceInfo>()
        var isResolving = false
        var emptyStatusResId = R.string.servers_searching

        fun publishState() {
            trySend(
                DiscoveryState(
                    servers = resolvedServers.values.toList(),
                    statusStringResId = if (resolvedServers.isEmpty()) emptyStatusResId else R.string.servers_nearby,
                ),
            )
        }

        fun resolveNextService() {
            if (!isActive || isResolving) return
            val serviceInfo = pendingResolveQueue.removeFirstOrNull() ?: return
            val serviceName = serviceInfo.serviceName
            isResolving = true
            val resolveListener =
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(
                        service: NsdServiceInfo,
                        errorCode: Int,
                    ) = finishResolve(null)

                    override fun onServiceResolved(service: NsdServiceInfo) = finishResolve(service)

                    private fun finishResolve(resolvedInfo: NsdServiceInfo?) {
                        mainHandler.post {
                            isResolving = false
                            if (!isActive) return@post
                            if (discoveredServices[serviceName] === serviceInfo) {
                                val hostAddress = resolvedInfo?.host
                                val port = resolvedInfo?.port ?: 0
                                if (hostAddress != null &&
                                    hostAddress.address.size == 4 &&
                                    hostAddress.isSiteLocalAddress &&
                                    port in 1..65535
                                ) {
                                    val label = serviceName.removePrefix("Haus-").removeSuffix("-$port").ifBlank { serviceName }
                                    resolvedServers[serviceName] = Server(label, "${hostAddress.hostAddress}:$port")
                                } else {
                                    discoveredServices.remove(serviceName)
                                }
                                publishState()
                            }
                            resolveNextService()
                        }
                    }
                }
            try {
                nsdManager.resolveService(serviceInfo, resolveListener)
            } catch (_: RuntimeException) {
                resolveListener.onResolveFailed(serviceInfo, 0)
            }
        }

        val discoveryListener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}

                override fun onDiscoveryStopped(serviceType: String) {}

                override fun onStopDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {}

                override fun onStartDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {
                    trySend(DiscoveryState(statusStringResId = R.string.servers_unavailable))
                    close()
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    mainHandler.post {
                        val serviceName = serviceInfo.serviceName
                        if (!isActive ||
                            discoveredServices.size >= 32 ||
                            serviceName in discoveredServices ||
                            !serviceName.matches(Regex("[a-zA-Z0-9-]{1,63}"))
                        ) {
                            return@post
                        }
                        discoveredServices[serviceName] = serviceInfo
                        pendingResolveQueue.add(serviceInfo)
                        resolveNextService()
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    mainHandler.post {
                        discoveredServices.remove(serviceInfo.serviceName)?.let { pendingResolveQueue.remove(it) }
                        resolvedServers.remove(serviceInfo.serviceName)
                        publishState()
                    }
                }
            }
        publishState()
        val timeoutJob =
            launch {
                delay(7000.milliseconds)
                emptyStatusResId = R.string.servers_empty
                publishState()
            }
        try {
            nsdManager.discoverServices("_hausmedia._tcp.", NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (_: RuntimeException) {
            discoveryListener.onStartDiscoveryFailed("", 0)
        }
        awaitClose {
            timeoutJob.cancel()
            runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
        }
    }
