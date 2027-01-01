package haus.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal const val SAMPLE = "sample://local/"

// A library made only of downloaded titles, used without a server.
internal const val DOWNLOADS = "downloads://local/"

internal data class Conflict(
    val local: Title,
    val server: Title,
    val play: Boolean = false,
)

internal data class Title(
    val id: String,
    val name: String,
    val category: String,
    val folder: String = "",
    val fileTitle: String = "",
    val format: String = "mp4",
    val artist: String = "",
    val album: String = "",
    val year: String = "",
    val genre: String = "",
    val track: String = "",
    val overview: String = "",
    val source: String = "",
    val artwork: String = "",
    val audio: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val updated: Long = 0,
    val version: Long = 0,
) {
    val search =
        listOf(category, folder, name, fileTitle, artist, album, genre, year)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
    val music get() = audio && !category.contains("book", true) && format != "m4b"
}

internal fun JSONObject.title() =
    Title(
        getString("ID"),
        optString("Title"),
        optString("Category"),
        optString("Folder"),
        optString("FileTitle"),
        optString("Format"),
        optString("Artist"),
        optString("Album"),
        optString("Year"),
        optString("Genre"),
        optString("Track"),
        optString("Overview"),
        optString("Source"),
        optString("Art"),
        optBoolean("Audio"),
        optLong("Position"),
        optLong("Duration"),
        optLong("Updated"),
        optLong("Version"),
    )

internal fun List<Title>.matching(
    filter: String,
    query: String,
    saved: Set<String> = emptySet(),
): List<Title> {
    val q = query.trim().lowercase(Locale.ROOT)
    val hits =
        filter {
            val included =
                filter == "All" ||
                    filter == it.category ||
                    filter == "Recent" &&
                    it.position > 0 ||
                    filter == "Downloaded" &&
                    it.id in saved
            included && q in it.search
        }
    return if (filter == "Recent") hits.sortedByDescending { it.updated } else hits
}

internal fun clock(ms: Long): String {
    val s = ms / 1000
    return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

internal fun describe(vararg fields: String) = fields.filter(String::isNotBlank).distinct().joinToString("  ·  ")

internal class AccessEnded : IOException()

// A single queue preserves the order of bookmark writes and subsequent title reads,
// including when the player is closed or switched to a different output.
private val libraryIO = Dispatchers.IO.limitedParallelism(1)
internal val progressScope = CoroutineScope(SupervisorJob() + libraryIO)

internal class Library(
    private val context: Context,
) {
    val downloads = Downloads(context)
    private val samples = context.getSharedPreferences("samples", 0)
    private val names = listOf("Tidal Light", "Amber Valley", "Night Passage", "Still Waters", "Ember Ridge", "Violet Hour")
    private val groups = listOf("Coast", "Mountains", "Night", "Coast", "Mountains", "Night")
    private val images = Dispatchers.IO.limitedParallelism(3)
    private val cache =
        object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ) = value.allocationByteCount
        }

    fun clear() = cache.evictAll()

    private fun connection(url: String) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 8000
            instanceFollowRedirects = false
        }

    private fun request(
        url: String,
        body: JSONObject? = null,
        method: String = "PUT",
    ): String {
        val c = connection(url)
        try {
            if (body != null) {
                c.requestMethod = method
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            when (c.responseCode) {
                403 -> throw AccessEnded()
                409 -> throw ConcurrentModificationException()
                200 -> Unit
                else -> throw IOException("Request failed")
            }
            return c.inputStream.bufferedReader().use {
                if (method != "POST") {
                    it.readText()
                } else {
                    val buf = CharArray(1025)
                    var n = 0
                    while (n < buf.size) {
                        val size = it.read(buf, n, buf.size - n)
                        if (size < 0) break
                        n += size
                    }
                    require(n < buf.size)
                    String(buf, 0, n)
                }
            }
        } finally {
            c.disconnect()
        }
    }

    suspend fun connect(
        root: String,
        name: String,
        token: String,
        cancel: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", name).put("token", token).put("cancel", cancel)
        JSONObject(request(root + "connect", body, "POST")).getString("state")
    }

    private fun sample(index: Int) =
        Title(
            index.toString(),
            names[index],
            groups[index],
            groups[index] + " / Silent short",
            overview = "A 40-second animated landscape from the Haus Media sample library. This clip has no sound.",
            position = samples.getInt("pos$index", 0).toLong(),
            duration = 40000,
            updated = samples.getLong("time$index", 0),
        )

    suspend fun list(base: String) =
        withContext(libraryIO) {
            if (base == SAMPLE) {
                names.indices.map(::sample)
            } else if (base == DOWNLOADS) {
                downloads.titles()
            } else {
                val data = JSONArray(request(base + "library"))
                List(data.length()) { data.getJSONObject(it).title() }
            }
        }

    suspend fun fetch(
        base: String,
        id: String,
    ) = withContext(libraryIO) { JSONObject(request(base + "library/$id")).title() }

    suspend fun open(
        base: String,
        id: String,
    ) = withContext(libraryIO) {
        val saved = downloads[id]?.title
        if (base != SAMPLE && saved != null && downloads.ready(id)) {
            saved to Uri.fromFile(downloads.file(saved))
        } else if (base == DOWNLOADS) {
            throw IOException("Download unavailable")
        } else if (base == SAMPLE) {
            val title = sample(id.toInt())
            val file = File(context.cacheDir, "scene$id.mp4")
            context.assets.open("sample/scene$id.mp4").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            title to Uri.fromFile(file)
        } else {
            JSONObject(request(base + "library/$id")).title() to Uri.parse(base + "media/$id")
        }
    }

    // Called only on progressScope.
    fun save(
        base: String,
        id: String,
        position: Long,
        duration: Long,
        version: Long,
    ): Long {
        if (base == SAMPLE) {
            samples
                .edit()
                .putInt("pos$id", position.toInt())
                .putLong("time$id", System.currentTimeMillis())
                .apply()
            return version
        }
        val saved = downloads[id] != null
        downloads.record(id, position, duration)
        if (base == DOWNLOADS) return version
        return try {
            send(base, id, position, duration, version).also { downloads.synced(id, it) }
        } catch (e: IOException) {
            // Downloaded titles keep their progress and sync on a later refresh.
            if (!saved) throw e
            version
        } catch (e: ConcurrentModificationException) {
            if (!saved) throw e
            version
        }
    }

    private fun send(
        base: String,
        id: String,
        position: Long,
        duration: Long,
        version: Long,
    ): Long {
        val body = JSONObject().put("Position", position).put("Duration", duration).put("Version", version)
        return JSONObject(request(base + "progress/$id", body)).getLong("Version")
    }

    private fun push(
        base: String,
        local: Title,
        version: Long,
    ) {
        downloads.synced(local.id, send(base, local.id, local.position, local.duration, version))
    }

    /** Syncs downloaded titles with the server and returns those that need the user's choice. */
    suspend fun sync(
        base: String,
        server: List<Title>,
    ) = withContext(libraryIO) {
        server.mapNotNull { title ->
            val local = downloads[title.id] ?: return@mapNotNull null
            when (reconcile(local, title)) {
                Sync.PULL -> downloads.adopt(title)
                Sync.PUSH ->
                    try {
                        push(base, local.title, title.version)
                    } catch (_: IOException) {
                        // Still dirty, so the next refresh retries.
                    } catch (_: ConcurrentModificationException) {
                    }
                Sync.ASK -> return@mapNotNull Conflict(local.title, title)
            }
            null
        }
    }

    suspend fun resolve(
        base: String,
        conflict: Conflict,
        keepDevice: Boolean,
    ) = withContext(libraryIO) {
        if (keepDevice) {
            push(base, downloads[conflict.local.id]?.title ?: conflict.local, conflict.server.version)
        } else {
            downloads.adopt(conflict.server)
        }
    }

    suspend fun download(
        base: String,
        id: String,
    ) = withContext(Dispatchers.IO) {
        val title = fetch(base, id)
        val cover =
            if (title.artwork.isEmpty()) {
                null
            } else {
                val c = connection(base + "art/$id")
                try {
                    if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null
                } catch (_: IOException) {
                    null
                } finally {
                    c.disconnect()
                }
            }
        downloads.start(base + "media/$id", title, cover)
    }

    suspend fun settings(base: String) = withContext(libraryIO) { JSONObject(request(base + "settings")) }

    suspend fun update(
        base: String,
        route: String,
        data: JSONObject,
    ) = withContext(libraryIO) {
        request(base + route, data)
        clear()
    }

    suspend fun cover(
        base: String,
        title: Title,
    ): Bitmap? =
        withContext(images) {
            val stored = downloads.art(title.id).takeIf { base != SAMPLE && it.isFile }
            if (base != SAMPLE && stored == null && (base == DOWNLOADS || title.artwork.isEmpty())) return@withContext null
            val key = base + title.artwork.ifEmpty { title.id }
            cache.get(key)?.let { return@withContext it }
            try {
                val bitmap =
                    if (base == SAMPLE) {
                        context.assets.open("sample/scene${title.id}.jpg").use { BitmapFactory.decodeStream(it) }
                    } else if (stored != null) {
                        BitmapFactory.decodeFile(stored.path)
                    } else {
                        val c = connection(base + "art/" + title.id)
                        try {
                            if (c.responseCode != 200) return@withContext null
                            c.inputStream.use { BitmapFactory.decodeStream(it) }
                        } finally {
                            c.disconnect()
                        }
                    }
                ensureActive()
                bitmap?.also { cache.put(key, it) }
            } catch (_: IOException) {
                null
            }
        }
}
