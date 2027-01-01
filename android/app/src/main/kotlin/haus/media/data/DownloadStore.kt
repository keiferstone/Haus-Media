package haus.media.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import haus.media.model.Title
import haus.media.model.toJson
import haus.media.model.toTitle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

internal data class Download(
    // Position, duration, version and updated hold this device's progress.
    val title: Title,
    val isDirty: Boolean = false,
    val isDone: Boolean = false,
    val hasFailed: Boolean = false,
    val progressPercent: Int = 0,
)

internal enum class SyncAction { PULL, PUSH, ASK }

/** Decides how to reconcile offline progress with the server's copy of a title. */
internal fun reconcileProgress(
    localDownload: Download,
    serverTitle: Title,
) = when {
    !localDownload.isDirty -> SyncAction.PULL
    serverTitle.version == localDownload.title.version -> SyncAction.PUSH
    serverTitle.position == localDownload.title.position -> SyncAction.PULL
    else -> SyncAction.ASK
}

internal class DownloadStore(
    private val context: Context,
) {
    private val sharedPreferences = context.getSharedPreferences("downloads", 0)
    private val workManager by lazy { WorkManager.getInstance(context) }
    private val artworkDirectory = File(context.filesDir, "art")
    private val downloadsFlow = MutableStateFlow(loadDownloads())
    val state = downloadsFlow.asStateFlow()

    private fun loadDownloads() =
        sharedPreferences.all.values.filterIsInstance<String>().associate { serialized ->
            val jsonObject = JSONObject(serialized)
            val title = jsonObject.getJSONObject("title").toTitle()
            title.id to Download(title, jsonObject.optBoolean("dirty"), jsonObject.optBoolean("done"))
        }

    operator fun get(titleId: String) = downloadsFlow.value[titleId]

    fun mediaFile(title: Title) = File(context.getExternalFilesDir(DOWNLOADS_FOLDER), "${title.id}.${title.format}")

    fun artworkFile(titleId: String) = File(artworkDirectory, titleId)

    fun isReady(titleId: String) = get(titleId)?.let { it.isDone && mediaFile(it.title).isFile } == true

    fun completedTitles(endpoint: String) =
        downloadsFlow.value
            .forLibrary(endpoint)
            .values
            .map { it.title }
            .filter { isReady(it.id) }
            .sortedBy { it.name.lowercase() }

    @Synchronized
    private fun saveDownload(download: Download) {
        val jsonObject =
            JSONObject()
                .put("title", download.title.toJson())
                .put("dirty", download.isDirty)
                .put("done", download.isDone)
        sharedPreferences.edit().putString(download.title.id, jsonObject.toString()).apply()
        downloadsFlow.value = downloadsFlow.value + (download.title.id to download)
    }

    @Synchronized
    fun startDownload(
        downloadUrl: String,
        title: Title,
        artworkBytes: ByteArray?,
    ) {
        // Both values come from the server and become part of a file name.
        require(title.id.all { it.isLetterOrDigit() || it == '_' } && title.format.all(Char::isLetterOrDigit))
        val existingDownload = get(title.id)
        deleteDownloadFiles(mediaFile(title))
        if (artworkBytes != null) {
            artworkDirectory.mkdirs()
            artworkFile(title.id).writeBytes(artworkBytes)
        }
        val workRequest =
            OneTimeWorkRequestBuilder<DownloadCoroutineWorker>()
                .setInputData(
                    workDataOf(
                        DownloadCoroutineWorker.URL_KEY to downloadUrl,
                        DownloadCoroutineWorker.PATH_KEY to mediaFile(title).path,
                        DownloadCoroutineWorker.NAME_KEY to title.name,
                    ),
                ).setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
        workManager.enqueueUniqueWork(title.id, ExistingWorkPolicy.REPLACE, workRequest)
        val preservedTitle = existingDownload?.takeIf { it.isDirty }?.title
        saveDownload(
            Download(
                title =
                    if (preservedTitle == null) {
                        title
                    } else {
                        title.copy(
                            position = preservedTitle.position,
                            duration = preservedTitle.duration,
                            version = preservedTitle.version,
                            updated = preservedTitle.updated,
                        )
                    },
                isDirty = preservedTitle != null,
            ),
        )
    }

    @Synchronized
    fun removeDownload(titleId: String) {
        val download = get(titleId) ?: return
        workManager.cancelUniqueWork(titleId)
        deleteDownloadFiles(mediaFile(download.title))
        artworkFile(titleId).delete()
        sharedPreferences.edit().remove(titleId).apply()
        downloadsFlow.value = downloadsFlow.value - titleId
    }

    @Synchronized
    fun cancelPendingDownloads() {
        downloadsFlow.value.keys
            .filterNot(::isReady)
            .forEach(::removeDownload)
    }

    @Synchronized
    fun recordProgress(
        titleId: String,
        position: Long,
        duration: Long,
    ) {
        val download = get(titleId) ?: return
        val updatedTitle = download.title.copy(position = position, duration = duration, updated = System.currentTimeMillis())
        saveDownload(download.copy(title = updatedTitle, isDirty = true))
    }

    /** Marks local progress as stored on the server. */
    @Synchronized
    fun markSynced(
        titleId: String,
        version: Long,
    ) {
        val download = get(titleId) ?: return
        saveDownload(download.copy(title = download.title.copy(version = version), isDirty = false))
    }

    /** Replaces local progress and details with the server's copy. */
    @Synchronized
    fun adoptServerTitle(serverTitle: Title) {
        val download = get(serverTitle.id) ?: return
        saveDownload(download.copy(title = serverTitle.copy(format = download.title.format), isDirty = false))
    }

    @Synchronized
    fun pollDownloadStates() {
        for (download in downloadsFlow.value.values) {
            val fileExists = mediaFile(download.title).isFile
            if (download.isDone && fileExists) continue
            // The worker only moves a file into place once it is complete.
            val nextDownload =
                if (download.isDone) {
                    download.copy(isDone = false, hasFailed = true)
                } else if (fileExists) {
                    download.copy(isDone = true, hasFailed = false)
                } else {
                    val workInfo =
                        workManager
                            .getWorkInfosForUniqueWork(download.title.id)
                            .get()
                            .lastOrNull()
                    download.copy(
                        hasFailed =
                            workInfo == null ||
                                workInfo.state == WorkInfo.State.FAILED ||
                                workInfo.state == WorkInfo.State.CANCELLED,
                        // A retry has no progress yet, so keep showing what was reached.
                        progressPercent =
                            workInfo?.progress?.getInt(DownloadCoroutineWorker.PERCENT_KEY, download.progressPercent) ?: 0,
                    )
                }
            if (nextDownload.isDone != download.isDone) {
                saveDownload(nextDownload)
            } else if (nextDownload != download) {
                downloadsFlow.value = downloadsFlow.value + (nextDownload.title.id to nextDownload)
            }
        }
    }

    private fun deleteDownloadFiles(mediaFile: File) {
        mediaFile.delete()
        DownloadCoroutineWorker.partialFileFor(mediaFile).delete()
        DownloadCoroutineWorker.etagFileFor(mediaFile).delete()
    }

    private companion object {
        const val DOWNLOADS_FOLDER = "downloads"
    }
}
