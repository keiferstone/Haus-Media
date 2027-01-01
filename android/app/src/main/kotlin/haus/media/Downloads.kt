package haus.media

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

internal data class Download(
    // Position, duration, version and updated hold this device's progress.
    val title: Title,
    val request: Long,
    val dirty: Boolean = false,
    val done: Boolean = false,
    val failed: Boolean = false,
    val percent: Int = 0,
)

internal enum class Sync { PULL, PUSH, ASK }

/** Decides how to reconcile offline progress with the server's copy of a title. */
internal fun reconcile(
    local: Download,
    server: Title,
) = when {
    !local.dirty -> Sync.PULL
    server.version == local.title.version -> Sync.PUSH
    server.position == local.title.position -> Sync.PULL
    else -> Sync.ASK
}

internal class Downloads(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences("downloads", 0)
    private val manager = context.getSystemService(DownloadManager::class.java)!!
    private val art = File(context.filesDir, "art")
    private val items = MutableStateFlow(load())
    val state = items.asStateFlow()

    private fun load() =
        prefs.all.values.filterIsInstance<String>().associate {
            val json = JSONObject(it)
            val title = json.getJSONObject("title").title()
            title.id to Download(title, json.getLong("request"), json.optBoolean("dirty"), json.optBoolean("done"))
        }

    operator fun get(id: String) = items.value[id]

    fun file(title: Title) = File(context.getExternalFilesDir(FOLDER), "${title.id}.${title.format}")

    fun art(id: String) = File(art, id)

    fun ready(id: String) = get(id)?.let { it.done && file(it.title).isFile } == true

    fun titles() =
        items.value.values
            .map { it.title }
            .filter { ready(it.id) }
            .sortedBy { it.name.lowercase() }

    @Synchronized
    private fun put(download: Download) {
        val json =
            JSONObject()
                .put("title", download.title.json())
                .put("request", download.request)
                .put("dirty", download.dirty)
                .put("done", download.done)
        prefs.edit().putString(download.title.id, json.toString()).apply()
        items.value = items.value + (download.title.id to download)
    }

    @Synchronized
    fun start(
        url: String,
        title: Title,
        cover: ByteArray?,
    ) {
        // Both values come from the server and become part of a file name.
        require(title.id.all(Char::isLetterOrDigit) && title.format.all(Char::isLetterOrDigit))
        val old = get(title.id)
        if (old != null) manager.remove(old.request)
        file(title).delete()
        if (cover != null) {
            art.mkdirs()
            art(title.id).writeBytes(cover)
        }
        val request =
            DownloadManager
                .Request(Uri.parse(url))
                .setTitle(title.name)
                .setDescription("Haus Media")
                .setDestinationInExternalFilesDir(context, FOLDER, file(title).name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
        val kept = old?.takeIf { it.dirty }?.title
        put(
            Download(
                if (kept == null) {
                    title
                } else {
                    title.copy(position = kept.position, duration = kept.duration, version = kept.version, updated = kept.updated)
                },
                manager.enqueue(request),
                dirty = kept != null,
            ),
        )
    }

    @Synchronized
    fun remove(id: String) {
        val download = get(id) ?: return
        manager.remove(download.request)
        file(download.title).delete()
        art(id).delete()
        prefs.edit().remove(id).apply()
        items.value = items.value - id
    }

    @Synchronized
    fun cancelPending() {
        items.value.keys
            .filterNot(::ready)
            .forEach(::remove)
    }

    @Synchronized
    fun record(
        id: String,
        position: Long,
        duration: Long,
    ) {
        val download = get(id) ?: return
        val title = download.title.copy(position = position, duration = duration, updated = System.currentTimeMillis())
        put(download.copy(title = title, dirty = true))
    }

    /** Marks local progress as stored on the server. */
    @Synchronized
    fun synced(
        id: String,
        version: Long,
    ) {
        val download = get(id) ?: return
        put(download.copy(title = download.title.copy(version = version), dirty = false))
    }

    /** Replaces local progress and details with the server's copy. */
    @Synchronized
    fun adopt(server: Title) {
        val download = get(server.id) ?: return
        put(download.copy(title = server.copy(format = download.title.format), dirty = false))
    }

    @Synchronized
    fun poll() {
        for (download in items.value.values) {
            val exists = file(download.title).isFile
            if (download.done && exists) continue
            var next = download.copy(done = false, failed = true)
            if (!download.done) {
                manager.query(DownloadManager.Query().setFilterById(download.request)).use { row ->
                    if (row.moveToFirst()) {
                        fun number(column: String) = row.getLong(row.getColumnIndexOrThrow(column))
                        val status = number(DownloadManager.COLUMN_STATUS).toInt()
                        val total = number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                        val bytes = number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                        next =
                            download.copy(
                                done = status == DownloadManager.STATUS_SUCCESSFUL && exists,
                                failed = status == DownloadManager.STATUS_FAILED,
                                percent = if (total > 0) (bytes * 100 / total).toInt() else 0,
                            )
                    }
                }
            }
            if (next.done != download.done) {
                put(next)
            } else if (next != download) {
                items.value = items.value + (next.title.id to next)
            }
        }
    }

    private companion object {
        const val FOLDER = "downloads"
    }
}

private fun Title.json() =
    JSONObject()
        .put("ID", id)
        .put("Title", name)
        .put("Category", category)
        .put("Folder", folder)
        .put("FileTitle", fileTitle)
        .put("Format", format)
        .put("Artist", artist)
        .put("Album", album)
        .put("Year", year)
        .put("Genre", genre)
        .put("Track", track)
        .put("Overview", overview)
        .put("Source", source)
        .put("Art", artwork)
        .put("Audio", audio)
        .put("Position", position)
        .put("Duration", duration)
        .put("Updated", updated)
        .put("Version", version)
