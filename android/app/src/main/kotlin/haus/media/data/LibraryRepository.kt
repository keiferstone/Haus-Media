package haus.media.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.core.content.edit
import androidx.core.net.toUri
import haus.media.R
import haus.media.model.DOWNLOADS_ENDPOINT
import haus.media.model.ProgressConflict
import haus.media.model.SAMPLE_ENDPOINT
import haus.media.model.Title
import haus.media.model.toTitle
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal class AccessEndedIOException : IOException()

// A single queue preserves the order of bookmark writes and subsequent title reads,
// including when the player is closed or switched to a different output.
private val libraryIoDispatcher = Dispatchers.IO.limitedParallelism(1)
internal val progressWriteScope = CoroutineScope(SupervisorJob() + libraryIoDispatcher)

internal class LibraryRepository(
    private val context: Context,
) {
    val downloadStore = DownloadStore(context)
    private val samplePreferences = context.getSharedPreferences("samples", 0)
    private val sampleTitles = listOf("Tidal Light", "Amber Valley", "Night Passage", "Still Waters", "Ember Ridge", "Violet Hour")
    private val sampleCategories = listOf("Coast", "Mountains", "Night", "Coast", "Mountains", "Night")
    private val imageDecodeDispatcher = Dispatchers.IO.limitedParallelism(3)
    private val artworkCache =
        object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ) = value.allocationByteCount
        }

    fun clearArtworkCache() = artworkCache.evictAll()

    private fun openConnection(url: String) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 8000
            instanceFollowRedirects = false
        }

    private fun executeRequest(
        url: String,
        body: JSONObject? = null,
        method: String = "PUT",
    ): String {
        val connection = openConnection(url)
        try {
            if (body != null) {
                connection.requestMethod = method
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { outputStream -> outputStream.write(body.toString().toByteArray()) }
            }
            when (connection.responseCode) {
                403 -> throw AccessEndedIOException()
                409 -> throw ConcurrentModificationException()
                200 -> Unit
                else -> throw IOException("Request failed")
            }
            return connection.inputStream.bufferedReader().use { reader ->
                if (method != "POST") {
                    reader.readText()
                } else {
                    val buffer = CharArray(1025)
                    var charsRead = 0
                    while (charsRead < buffer.size) {
                        val readCount = reader.read(buffer, charsRead, buffer.size - charsRead)
                        if (readCount < 0) break
                        charsRead += readCount
                    }
                    require(charsRead < buffer.size)
                    String(buffer, 0, charsRead)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun requestConnectState(
        serverRootUrl: String,
        deviceName: String,
        deviceToken: String,
        isCancelled: Boolean = false,
    ): String =
        withContext(Dispatchers.IO) {
            val requestBody = JSONObject().put("name", deviceName).put("token", deviceToken).put("cancel", isCancelled)
            JSONObject(executeRequest(serverRootUrl + "connect", requestBody, "POST")).getString("state")
        }

    private fun buildSampleTitle(sampleIndex: Int) =
        Title(
            id = sampleIndex.toString(),
            name = sampleTitles[sampleIndex],
            category = sampleCategories[sampleIndex],
            folder = sampleCategories[sampleIndex] + " / Silent short",
            overview = context.getString(R.string.library_sample_overview),
            position = samplePreferences.getInt("pos$sampleIndex", 0).toLong(),
            duration = 40000,
            updated = samplePreferences.getLong("time$sampleIndex", 0),
        )

    suspend fun listTitles(libraryEndpoint: String) =
        withContext(libraryIoDispatcher) {
            if (libraryEndpoint == SAMPLE_ENDPOINT) {
                sampleTitles.indices.map(::buildSampleTitle)
            } else if (libraryEndpoint == DOWNLOADS_ENDPOINT) {
                downloadStore.completedTitles(libraryEndpoint)
            } else {
                val jsonArray = JSONArray(executeRequest(libraryEndpoint + "library"))
                val ids = LibraryTitleIds(libraryEndpoint)
                List(jsonArray.length()) { index ->
                    val title = jsonArray.getJSONObject(index).toTitle()
                    title.copy(id = ids.localId(title.id))
                }
            }
        }

    suspend fun fetchTitle(
        libraryEndpoint: String,
        titleId: String,
    ) = withContext(libraryIoDispatcher) {
        val serverId = LibraryTitleIds(libraryEndpoint).serverId(titleId)
        val title = JSONObject(executeRequest(libraryEndpoint + "library/$serverId")).toTitle()
        require(title.id == serverId)
        title.copy(id = titleId)
    }

    suspend fun openTitle(
        libraryEndpoint: String,
        titleId: String,
    ) = withContext(libraryIoDispatcher) {
        val serverId = if ("/device/" in libraryEndpoint) LibraryTitleIds(libraryEndpoint).serverId(titleId) else null
        val downloadedTitle = downloadStore[titleId]?.title
        if (libraryEndpoint != SAMPLE_ENDPOINT && downloadedTitle != null && downloadStore.isReady(titleId)) {
            downloadedTitle to Uri.fromFile(downloadStore.mediaFile(downloadedTitle))
        } else if (libraryEndpoint == DOWNLOADS_ENDPOINT) {
            throw IOException("Download unavailable")
        } else if (libraryEndpoint == SAMPLE_ENDPOINT) {
            val title = buildSampleTitle(titleId.toInt())
            val sampleDirectory = File(context.cacheDir, "samples")
            if (!sampleDirectory.isDirectory && !sampleDirectory.mkdirs()) throw IOException("Cannot create sample cache")
            val cachedFile = File(sampleDirectory, "scene$titleId.mp4")
            context.assets.open("sample/scene$titleId.mp4").use { inputStream ->
                cachedFile.outputStream().use { outputStream -> inputStream.copyTo(outputStream) }
            }
            title to Uri.fromFile(cachedFile)
        } else {
            fetchTitle(libraryEndpoint, titleId) to (libraryEndpoint + "media/$serverId").toUri()
        }
    }

    // Called only on progressWriteScope.
    fun saveProgress(
        libraryEndpoint: String,
        titleId: String,
        position: Long,
        duration: Long,
        version: Long,
    ): Long {
        if (libraryEndpoint == SAMPLE_ENDPOINT) {
            samplePreferences
                .edit {
                    putInt("pos$titleId", position.toInt())
                        .putLong("time$titleId", System.currentTimeMillis())
                }
            return version
        }
        if (libraryEndpoint != DOWNLOADS_ENDPOINT) require(LibraryTitleIds(libraryEndpoint).owns(titleId))
        val isDownloaded = downloadStore[titleId] != null
        downloadStore.recordProgress(titleId, position, duration)
        if (libraryEndpoint == DOWNLOADS_ENDPOINT) return version
        return try {
            sendProgress(libraryEndpoint, titleId, position, duration, version).also { nextVersion ->
                downloadStore.markSynced(titleId, nextVersion)
            }
        } catch (exception: IOException) {
            // Downloaded titles keep their progress and sync on a later refresh.
            if (!isDownloaded) throw exception
            version
        } catch (exception: ConcurrentModificationException) {
            if (!isDownloaded) throw exception
            version
        }
    }

    private fun sendProgress(
        libraryEndpoint: String,
        titleId: String,
        position: Long,
        duration: Long,
        version: Long,
    ): Long {
        val requestBody = JSONObject().put("Position", position).put("Duration", duration).put("Version", version)
        val serverId = LibraryTitleIds(libraryEndpoint).serverId(titleId)
        return JSONObject(executeRequest(libraryEndpoint + "progress/$serverId", requestBody)).getLong("Version")
    }

    private fun pushLocalProgress(
        libraryEndpoint: String,
        localTitle: Title,
        serverVersion: Long,
    ) {
        val nextVersion = sendProgress(libraryEndpoint, localTitle.id, localTitle.position, localTitle.duration, serverVersion)
        downloadStore.markSynced(localTitle.id, nextVersion)
    }

    /** Syncs downloaded titles with the server and returns those that need the user's choice. */
    suspend fun syncDownloads(
        libraryEndpoint: String,
        serverTitles: List<Title>,
    ) = withContext(libraryIoDispatcher) {
        val ids = LibraryTitleIds(libraryEndpoint)
        serverTitles.mapNotNull { serverTitle ->
            if (!ids.owns(serverTitle.id)) return@mapNotNull null
            val localDownload = downloadStore[serverTitle.id] ?: return@mapNotNull null
            when (reconcileProgress(localDownload, serverTitle)) {
                SyncAction.PULL -> downloadStore.adoptServerTitle(serverTitle)
                SyncAction.PUSH ->
                    try {
                        pushLocalProgress(libraryEndpoint, localDownload.title, serverTitle.version)
                    } catch (_: IOException) {
                        // Still dirty, so the next refresh retries.
                    } catch (_: ConcurrentModificationException) {
                    }
                SyncAction.ASK -> return@mapNotNull ProgressConflict(localDownload.title, serverTitle)
            }
            null
        }
    }

    suspend fun resolveConflict(
        libraryEndpoint: String,
        conflict: ProgressConflict,
        keepDeviceProgress: Boolean,
    ) = withContext(libraryIoDispatcher) {
        if (keepDeviceProgress) {
            val localTitle = downloadStore[conflict.localTitle.id]?.title ?: conflict.localTitle
            pushLocalProgress(libraryEndpoint, localTitle, conflict.serverTitle.version)
        } else {
            downloadStore.adoptServerTitle(conflict.serverTitle)
        }
    }

    suspend fun startDownload(
        libraryEndpoint: String,
        titleId: String,
    ) = withContext(Dispatchers.IO) {
        val serverId = LibraryTitleIds(libraryEndpoint).serverId(titleId)
        val title = fetchTitle(libraryEndpoint, titleId)
        val artworkBytes =
            if (title.artworkPath.isEmpty()) {
                null
            } else {
                val connection = openConnection(libraryEndpoint + "art/$serverId")
                try {
                    if (connection.responseCode == 200) connection.inputStream.use { it.readBytes() } else null
                } catch (_: IOException) {
                    null
                } finally {
                    connection.disconnect()
                }
            }
        downloadStore.startDownload(libraryEndpoint + "media/$serverId", title, artworkBytes)
    }

    suspend fun fetchMetadataSettings(libraryEndpoint: String) =
        withContext(libraryIoDispatcher) { JSONObject(executeRequest(libraryEndpoint + "settings")) }

    suspend fun updateMetadataSettings(
        libraryEndpoint: String,
        requestBody: JSONObject,
    ) = withContext(libraryIoDispatcher) {
        executeRequest(libraryEndpoint + "settings", requestBody)
        clearArtworkCache()
    }

    suspend fun loadArtwork(
        libraryEndpoint: String,
        title: Title,
    ): Bitmap? =
        withContext(imageDecodeDispatcher) {
            if (libraryEndpoint != SAMPLE_ENDPOINT && title.artworkPath.isEmpty()) return@withContext null
            val cacheKey = title.artworkCacheKey
            artworkCache.get(cacheKey)?.let { return@withContext it }
            try {
                val bitmap =
                    if (libraryEndpoint == SAMPLE_ENDPOINT) {
                        context.assets.open("sample/scene${title.id}.jpg").use { BitmapFactory.decodeStream(it) }
                    } else if (title.framePosition > 0) {
                        val preview = if (libraryEndpoint == DOWNLOADS_ENDPOINT) null else loadServerArtwork(libraryEndpoint, title.id)
                        preview ?: return@withContext downloadedArtwork(title.id)
                    } else {
                        val saved = downloadStore.artworkFile(title.id)
                        // A download may still have the old cover after the server rebuilds its index.
                        val bytes = if (saved.isFile) saved.readBytes() else null
                        if (bytes != null && MessageDigest.getInstance("SHA-256").digest(bytes).toHexString() == title.artworkPath) {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        } else if (libraryEndpoint == DOWNLOADS_ENDPOINT) {
                            null
                        } else {
                            loadServerArtwork(libraryEndpoint, title.id)
                        }
                    }
                ensureActive()
                bitmap?.also { artworkCache.put(cacheKey, it) }
            } catch (_: IOException) {
                if (title.framePosition > 0) downloadedArtwork(title.id) else null
            }
        }

    private fun downloadedArtwork(titleId: String): Bitmap? {
        val file = downloadStore.artworkFile(titleId)
        return if (file.isFile) BitmapFactory.decodeFile(file.path) else null
    }

    private fun loadServerArtwork(
        libraryEndpoint: String,
        titleId: String,
    ): Bitmap? {
        val serverId = LibraryTitleIds(libraryEndpoint).serverId(titleId)
        val connection = openConnection(libraryEndpoint + "art/$serverId")
        return try {
            if (connection.responseCode != 200) return null
            connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally {
            connection.disconnect()
        }
    }
}
