package haus.media

import android.app.Application
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.security.SecureRandom

internal data class Catalog(
    val titles: List<Title> = emptyList(),
    val filters: List<String> = listOf("All", "Recent"),
    val loading: Boolean = false,
    val error: String? = null,
)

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
        active = true
        refresh()
    }

    fun pause() {
        active = false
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
            catalog.value = Catalog()
        }
        base = endpoint
        if (!sample) {
            if (base.isEmpty()) {
                prefs.edit().clear().apply()
            } else {
                prefs.edit().putString("base", base).apply()
            }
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
                        val titles = library.list(endpoint)
                        val categories = titles.map { it.category }.filter { it.isNotBlank() }.toSortedSet(String.CASE_INSENSITIVE_ORDER)
                        val filters = (listOf("All", "Recent") + categories).distinct()
                        if (filter !in filters) filter = "All"
                        catalog.value = Catalog(titles, filters)
                    } else {
                        val (title, uri) = library.open(endpoint, id)
                        catalog.update { it.copy(loading = false) }
                        resumeId = id
                        player = Playback(this@HausModel, if (restart) title.copy(position = 0) else title, uri, endpoint)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: AccessEnded) {
                    switchLibrary("")
                    notifyUser("Device access ended. Choose your server to reconnect.")
                } catch (_: Exception) {
                    catalog.update { it.copy(loading = false, error = "Unable to open media. Check your connection and refresh.") }
                }
            }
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
        player?.close()
        cast.release()
    }
}
