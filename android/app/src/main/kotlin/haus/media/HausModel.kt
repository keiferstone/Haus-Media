package haus.media

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom

internal data class Catalog(
    val titles: List<Title> = emptyList(),
    val filters: List<String> = listOf("All", "Recent"),
    val loading: Boolean = false,
    val error: String? = null,
    val offline: Boolean = false,
)

private fun catalogOf(
    titles: List<Title>,
    offline: Boolean = false,
    error: String? = null,
): Catalog {
    val categories = titles.map { it.category }.filter { it.isNotBlank() }.toSortedSet(String.CASE_INSENSITIVE_ORDER)
    return Catalog(titles, (listOf("All", "Recent") + categories).distinct(), offline = offline, error = error)
}

internal class HausModel(
    app: Application,
) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("haus", 0)
    val library = Library(app)
    val cast = Outputs(app)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val privacy =
        app.assets
            .open("privacy.txt")
            .bufferedReader()
            .use { it.readText() }
    private val catalog = MutableStateFlow(Catalog())
    val state = catalog.asStateFlow()
    var base by mutableStateOf(
        prefs
            .getString("base", "")
            .orEmpty()
            .takeIf { "/device/" in it }
            .orEmpty(),
    )
        private set
    val sample get() = base == SAMPLE
    val server get() = "/device/" in base
    val downloads = library.downloads.state
    var conflicts by mutableStateOf(emptyList<Conflict>())
        private set
    private var polling: Job? = null
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)!!
    private val reconnect =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                viewModelScope.launch { if (catalog.value.offline) refresh() }
            }
        }
    var query by mutableStateOf("")
    var filter by mutableStateOf("All")
    var player by mutableStateOf<Playback?>(null)
        private set
    var picker by mutableStateOf(false)
    var resumeId by mutableStateOf<String?>(null)
    private var loading: Job? = null
    private var active = false

    init {
        if (base.isEmpty()) {
            prefs
                .edit()
                .remove("base")
                .remove("host")
                .apply()
        }
    }

    fun notifyUser(message: String) {
        messages.tryEmit(message)
    }

    fun resume() {
        if (!active) connectivity.registerDefaultNetworkCallback(reconnect)
        active = true
        polling?.cancel()
        polling =
            viewModelScope.launch {
                while (true) {
                    withContext(Dispatchers.IO) { library.downloads.poll() }
                    delay(1000)
                }
            }
        refresh()
    }

    fun pause() {
        if (active) connectivity.unregisterNetworkCallback(reconnect)
        active = false
        polling?.cancel()
        picker = false
        loading?.cancel()
        player?.let { if (!CastService.running(it)) closePlayer() }
    }

    fun switchLibrary(endpoint: String) {
        loading?.cancel()
        if (endpoint != base) {
            cast.select(null)
            library.clear()
            query = ""
            filter = "All"
            resumeId = null
            conflicts = emptyList()
            catalog.value = Catalog()
        }
        // Finished downloads stay; unfinished ones still need the forgotten credential.
        if (server && endpoint.isEmpty()) library.downloads.cancelPending()
        base = endpoint
        if (base.isEmpty()) {
            prefs.edit().clear().apply()
        } else if (server) {
            prefs.edit().putString("base", base).apply()
        }
        refresh()
    }

    suspend fun requestAccess(
        address: String,
        tv: Boolean,
        status: (String) -> Unit,
    ) {
        val root = "http://$address/"
        if (base.startsWith(root + "device/")) return
        val token =
            ByteArray(32)
                .also { SecureRandom().nextBytes(it) }
                .joinToString("") { "%02x".format(it) }
        val name = Build.MODEL + if (tv) " (TV)" else " (phone)"
        val until = SystemClock.elapsedRealtime() + 300000
        var accepted = false
        try {
            while (SystemClock.elapsedRealtime() < until) {
                val result = library.connect(root, name, token)
                when (result) {
                    "allowed" -> {
                        accepted = true
                        switchLibrary(root + "device/$token/")
                        return
                    }
                    "pending", "setup" -> status(result)
                    else -> {
                        status("denied")
                        return
                    }
                }
                delay(2500)
            }
            status("expired")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            status("error")
        } finally {
            if (!accepted) {
                viewModelScope.launch {
                    runCatching { library.connect(root, name, token, cancel = true) }
                }
            }
        }
    }

    fun refresh(
        id: String? = null,
        restart: Boolean = false,
    ) {
        if (!active || base.isBlank() || player != null) return
        loading?.cancel()
        val endpoint = base
        catalog.update { it.copy(loading = true, error = null) }
        loading =
            viewModelScope.launch {
                try {
                    if (id == null) {
                        show(endpoint)
                    } else if (readyToPlay(endpoint, id, restart)) {
                        val (title, uri) = library.open(endpoint, id)
                        catalog.update { it.copy(loading = false) }
                        resumeId = id
                        player = Playback(this@HausModel, if (restart) title.copy(position = 0) else title, uri, endpoint)
                    } else {
                        catalog.update { it.copy(loading = false) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: AccessEnded) {
                    switchLibrary("")
                    notifyUser("Device access ended. Choose your server to reconnect.")
                } catch (e: Exception) {
                    val saved = library.downloads.titles()
                    if (id == null && e is IOException && saved.isNotEmpty()) {
                        publish(catalogOf(saved, offline = true, error = "Server unreachable. Showing downloads."))
                    } else {
                        catalog.update { it.copy(loading = false, error = "Unable to open media. Check your connection and refresh.") }
                    }
                }
            }
    }

    private fun publish(next: Catalog) {
        if (filter !in next.filters && filter != "Downloaded") filter = "All"
        catalog.value = next
    }

    private suspend fun show(endpoint: String) {
        var titles = library.list(endpoint)
        if ("/device/" in endpoint) {
            conflicts = library.sync(endpoint, titles)
            val saved = library.downloads.state.value
            val listed = titles.mapTo(mutableSetOf()) { it.id }
            titles =
                titles.map { title ->
                    val local = saved[title.id]?.title ?: return@map title
                    title.copy(position = local.position, updated = local.updated)
                } + library.downloads.titles().filterNot { it.id in listed }
        }
        publish(catalogOf(titles))
    }

    // Reconciles a downloaded title before playing it, unless the server can't be reached.
    private suspend fun readyToPlay(
        endpoint: String,
        id: String,
        restart: Boolean,
    ): Boolean {
        if ("/device/" !in endpoint || catalog.value.offline || !library.downloads.ready(id)) return true
        val conflict =
            try {
                library.sync(endpoint, listOf(library.fetch(endpoint, id))).firstOrNull()
            } catch (e: AccessEnded) {
                throw e
            } catch (_: IOException) {
                null
            }
        if (conflict == null) return true
        if (restart) {
            // Starting over replaces both positions.
            library.downloads.synced(id, conflict.server.version)
            return true
        }
        conflicts = listOf(conflict.copy(play = true))
        return false
    }

    fun resolve(keepDevice: Boolean) {
        val conflict = conflicts.firstOrNull() ?: return
        val endpoint = base
        conflicts = conflicts.drop(1)
        viewModelScope.launch {
            try {
                library.resolve(endpoint, conflict, keepDevice)
                if (endpoint == base) refresh(conflict.local.id.takeIf { conflict.play })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notifyUser("Progress could not be synced. Refresh to try again.")
            }
        }
    }

    fun postponeConflict() {
        conflicts = conflicts.drop(1)
    }

    fun download(id: String) {
        val endpoint = base
        viewModelScope.launch {
            try {
                library.download(endpoint, id)
                notifyUser("Download started")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notifyUser("Download could not start. Check your connection and storage.")
            }
        }
    }

    fun removeDownload(id: String) {
        library.downloads.remove(id)
        refresh()
    }

    fun update(
        route: String,
        data: JSONObject,
        message: String,
        done: () -> Unit,
    ) {
        val endpoint = base
        viewModelScope.launch {
            try {
                library.update(endpoint, route, data)
                if (endpoint == base) {
                    done()
                    notifyUser(message)
                    refresh()
                }
            } catch (_: ConcurrentModificationException) {
                notifyUser("Settings changed on another device. Reopen settings.")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notifyUser("Request failed. Check the server and online settings.")
            }
        }
    }

    fun chooseOutput(item: org.videolan.libvlc.RendererItem?) {
        if (!cast.select(item)) return
        picker = false
        val current = player
        if (current == null) {
            notifyUser(if (item == null) "Playing on this phone" else "Next title will play on ${item.displayName}")
        } else {
            closePlayer(current.title.id)
        }
    }

    fun closePlayer(reopen: String? = null) {
        picker = false
        player?.close()
        player = null
        refresh(reopen)
    }

    override fun onCleared() {
        if (active) connectivity.unregisterNetworkCallback(reconnect)
        player?.close()
        cast.release()
    }
}
