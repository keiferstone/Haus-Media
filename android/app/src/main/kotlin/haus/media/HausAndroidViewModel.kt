package haus.media

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import haus.media.data.AccessEndedIOException
import haus.media.data.LibraryRepository
import haus.media.model.CatalogState
import haus.media.model.ProgressConflict
import haus.media.model.SAMPLE_ENDPOINT
import haus.media.model.createCatalogState
import haus.media.platform.CastOutputManager
import haus.media.platform.CastService
import haus.media.platform.PlaybackController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import org.videolan.libvlc.RendererItem
import java.io.IOException
import java.security.SecureRandom
import kotlin.time.Duration.Companion.milliseconds

internal class HausAndroidViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val sharedPreferences = application.getSharedPreferences("haus", 0)
    val libraryRepository = LibraryRepository(application)
    val castOutputManager = CastOutputManager(application)
    val userMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val privacyPolicyText =
        application.assets
            .open("privacy.txt")
            .bufferedReader()
            .use { it.readText() }
    private val mutableCatalogState = MutableStateFlow(CatalogState())
    val catalogState = mutableCatalogState.asStateFlow()
    var libraryEndpoint by mutableStateOf(
        sharedPreferences
            .getString("base", "")
            .orEmpty()
            .takeIf { "/device/" in it }
            .orEmpty(),
    )
        private set
    val isSampleLibrary get() = libraryEndpoint == SAMPLE_ENDPOINT
    val isServerLibrary get() = "/device/" in libraryEndpoint
    val downloadStates = libraryRepository.downloadStore.state
    var progressConflicts by mutableStateOf(emptyList<ProgressConflict>())
        private set
    private var downloadPollingJob: Job? = null
    private val connectivityManager = application.getSystemService(ConnectivityManager::class.java)!!
    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                viewModelScope.launch { if (mutableCatalogState.value.isOffline) refresh() }
            }
        }
    var searchQuery by mutableStateOf("")
    var activeFilter by mutableStateOf("All")
    var browseCollectionKey by mutableStateOf<String?>(null)
    var browseSeason by mutableStateOf<String?>(null)
    var activePlayback by mutableStateOf<PlaybackController?>(null)
        private set
    var isCastPickerVisible by mutableStateOf(false)
    var resumeFocusTitleId by mutableStateOf<String?>(null)
    private var loadingJob: Job? = null
    private var isActive = false

    init {
        if (libraryEndpoint.isEmpty()) {
            sharedPreferences
                .edit {
                    remove("base")
                        .remove("host")
                }
        }
    }

    private fun getString(
        stringResId: Int,
        vararg formatArgs: Any,
    ) = getApplication<Application>().getString(stringResId, *formatArgs)

    fun notifyUser(message: String) {
        userMessages.tryEmit(message)
    }

    fun onResume() {
        if (!isActive) connectivityManager.registerDefaultNetworkCallback(networkCallback)
        isActive = true
        downloadPollingJob?.cancel()
        downloadPollingJob =
            viewModelScope.launch {
                while (true) {
                    withContext(Dispatchers.IO) { libraryRepository.downloadStore.pollDownloadStates() }
                    delay(1000.milliseconds)
                }
            }
        refresh()
    }

    fun onPause() {
        if (isActive) connectivityManager.unregisterNetworkCallback(networkCallback)
        isActive = false
        downloadPollingJob?.cancel()
        isCastPickerVisible = false
        loadingJob?.cancel()
        activePlayback?.let { playback -> if (!CastService.isRunning(playback)) closePlayer() }
    }

    fun switchLibrary(targetEndpoint: String) {
        loadingJob?.cancel()
        if (targetEndpoint != libraryEndpoint) {
            castOutputManager.selectRenderer(null)
            libraryRepository.clearArtworkCache()
            searchQuery = ""
            activeFilter = "All"
            browseCollectionKey = null
            browseSeason = null
            resumeFocusTitleId = null
            progressConflicts = emptyList()
            mutableCatalogState.value = CatalogState()
        }
        // Finished downloads stay; unfinished ones still need the forgotten credential.
        if (isServerLibrary && targetEndpoint.isEmpty()) libraryRepository.downloadStore.cancelPendingDownloads()
        libraryEndpoint = targetEndpoint
        if (libraryEndpoint.isEmpty()) {
            sharedPreferences.edit { clear() }
        } else if (isServerLibrary) {
            sharedPreferences.edit { putString("base", libraryEndpoint) }
        }
        refresh()
    }

    suspend fun requestAccess(
        serverAddress: String,
        isTv: Boolean,
        onStatusChanged: (String) -> Unit,
    ) {
        val serverRootUrl = "http://$serverAddress/"
        if (libraryEndpoint.startsWith(serverRootUrl + "device/")) return
        val deviceToken =
            ByteArray(32)
                .also { SecureRandom().nextBytes(it) }
                .joinToString("") { "%02x".format(it) }
        val deviceName = Build.MODEL + getString(if (isTv) R.string.device_suffix_tv else R.string.device_suffix_phone)
        val deadlineMillis = SystemClock.elapsedRealtime() + 300000
        var isAccepted = false
        try {
            while (SystemClock.elapsedRealtime() < deadlineMillis) {
                val connectionState = libraryRepository.requestConnectState(serverRootUrl, deviceName, deviceToken)
                when (connectionState) {
                    "allowed" -> {
                        isAccepted = true
                        switchLibrary(serverRootUrl + "device/$deviceToken/")
                        return
                    }
                    "pending", "setup" -> onStatusChanged(connectionState)
                    else -> {
                        onStatusChanged("denied")
                        return
                    }
                }
                delay(2500.milliseconds)
            }
            onStatusChanged("expired")
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            onStatusChanged("error")
        } finally {
            if (!isAccepted) {
                viewModelScope.launch {
                    runCatching { libraryRepository.requestConnectState(serverRootUrl, deviceName, deviceToken, isCancelled = true) }
                }
            }
        }
    }

    fun refresh(
        titleId: String? = null,
        shouldRestart: Boolean = false,
        isPullRefresh: Boolean = false,
    ) {
        if (!isActive || libraryEndpoint.isBlank() || activePlayback != null) return
        loadingJob?.cancel()
        val currentEndpoint = libraryEndpoint
        mutableCatalogState.update { it.copy(isLoading = true, isPullRefreshing = isPullRefresh, errorMessage = null) }
        loadingJob =
            viewModelScope.launch {
                try {
                    if (titleId == null) {
                        loadCatalog(currentEndpoint)
                    } else if (isReadyToPlay(currentEndpoint, titleId, shouldRestart)) {
                        val (title, mediaUri) = libraryRepository.openTitle(currentEndpoint, titleId)
                        mutableCatalogState.update { it.copy(isLoading = false, isPullRefreshing = false) }
                        resumeFocusTitleId = titleId
                        activePlayback =
                            PlaybackController(
                                viewModel = this@HausAndroidViewModel,
                                title = if (shouldRestart) title.copy(position = 0) else title,
                                mediaUri = mediaUri,
                                libraryEndpoint = currentEndpoint,
                            )
                    } else {
                        mutableCatalogState.update { it.copy(isLoading = false, isPullRefreshing = false) }
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: AccessEndedIOException) {
                    switchLibrary("")
                    notifyUser(getString(R.string.library_access_ended))
                } catch (exception: Exception) {
                    val savedTitles = libraryRepository.downloadStore.completedTitles(currentEndpoint)
                    if (titleId == null && exception is IOException && savedTitles.isNotEmpty()) {
                        publishCatalogState(
                            createCatalogState(
                                titles = savedTitles,
                                isOffline = true,
                                errorMessage = getString(R.string.library_offline_downloads),
                            ),
                        )
                    } else {
                        mutableCatalogState.update {
                            it.copy(isLoading = false, isPullRefreshing = false, errorMessage = getString(R.string.library_open_error))
                        }
                    }
                }
            }
    }

    private fun publishCatalogState(nextCatalogState: CatalogState) {
        if (activeFilter !in nextCatalogState.filters && activeFilter != "Downloaded") activeFilter = "All"
        mutableCatalogState.value = nextCatalogState
    }

    private suspend fun loadCatalog(currentEndpoint: String) {
        var titles = libraryRepository.listTitles(currentEndpoint)
        if ("/device/" in currentEndpoint) {
            progressConflicts = libraryRepository.syncDownloads(currentEndpoint, titles)
            val savedDownloads = libraryRepository.downloadStore.state.value
            val serverTitleIds = titles.mapTo(mutableSetOf()) { it.id }
            titles =
                titles.map { serverTitle ->
                    val localTitle = savedDownloads[serverTitle.id]?.title ?: return@map serverTitle
                    serverTitle.copy(position = localTitle.position, updated = localTitle.updated)
                } + libraryRepository.downloadStore.completedTitles(currentEndpoint).filterNot { it.id in serverTitleIds }
        }
        publishCatalogState(createCatalogState(titles))
    }

    // Reconciles a downloaded title before playing it, unless the server can't be reached.
    private suspend fun isReadyToPlay(
        currentEndpoint: String,
        titleId: String,
        shouldRestart: Boolean,
    ): Boolean {
        if ("/device/" !in currentEndpoint ||
            mutableCatalogState.value.isOffline ||
            !libraryRepository.downloadStore.isReady(titleId)
        ) {
            return true
        }
        val conflict =
            try {
                libraryRepository
                    .syncDownloads(currentEndpoint, listOf(libraryRepository.fetchTitle(currentEndpoint, titleId)))
                    .firstOrNull()
            } catch (exception: AccessEndedIOException) {
                throw exception
            } catch (_: IOException) {
                null
            }
        if (conflict == null) return true
        if (shouldRestart) {
            // Starting over replaces both positions.
            libraryRepository.downloadStore.markSynced(titleId, conflict.serverTitle.version)
            return true
        }
        progressConflicts = listOf(conflict.copy(shouldPlayAfterResolve = true))
        return false
    }

    fun resolveConflict(keepDeviceProgress: Boolean) {
        val conflict = progressConflicts.firstOrNull() ?: return
        val currentEndpoint = libraryEndpoint
        progressConflicts = progressConflicts.drop(1)
        viewModelScope.launch {
            try {
                libraryRepository.resolveConflict(currentEndpoint, conflict, keepDeviceProgress)
                if (currentEndpoint == libraryEndpoint) {
                    refresh(conflict.localTitle.id.takeIf { conflict.shouldPlayAfterResolve })
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                notifyUser(getString(R.string.library_sync_error))
            }
        }
    }

    fun postponeConflict() {
        progressConflicts = progressConflicts.drop(1)
    }

    fun startDownload(titleId: String) {
        val currentEndpoint = libraryEndpoint
        viewModelScope.launch {
            try {
                libraryRepository.startDownload(currentEndpoint, titleId)
                notifyUser(getString(R.string.download_started))
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                notifyUser(getString(R.string.download_start_failed))
            }
        }
    }

    fun removeDownload(titleId: String) {
        libraryRepository.downloadStore.removeDownload(titleId)
        refresh()
    }

    fun updateMetadataSettings(
        requestBody: JSONObject,
        successMessage: String,
        onComplete: () -> Unit,
    ) {
        val currentEndpoint = libraryEndpoint
        viewModelScope.launch {
            try {
                libraryRepository.updateMetadataSettings(currentEndpoint, requestBody)
                if (currentEndpoint == libraryEndpoint) {
                    onComplete()
                    notifyUser(successMessage)
                    refresh()
                }
            } catch (_: ConcurrentModificationException) {
                notifyUser(getString(R.string.settings_changed_elsewhere))
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                notifyUser(getString(R.string.settings_request_failed))
            }
        }
    }

    fun chooseOutputRenderer(rendererItem: RendererItem?) {
        if (!castOutputManager.selectRenderer(rendererItem)) return
        isCastPickerVisible = false
        val currentPlayback = activePlayback
        if (currentPlayback == null) {
            notifyUser(
                if (rendererItem == null) {
                    getString(R.string.cast_playing_on_phone)
                } else {
                    getString(R.string.cast_next_on_device, rendererItem.displayName)
                },
            )
        } else {
            closePlayer(currentPlayback.title.id)
        }
    }

    fun closePlayer(reopenTitleId: String? = null) {
        isCastPickerVisible = false
        activePlayback?.close()
        activePlayback = null
        refresh(reopenTitleId)
    }

    override fun onCleared() {
        if (isActive) connectivityManager.unregisterNetworkCallback(networkCallback)
        activePlayback?.close()
        castOutputManager.release()
    }
}
