package haus.media.model

import org.json.JSONObject
import java.util.Locale

internal const val SAMPLE_ENDPOINT = "sample://local/"

// A library made only of downloaded titles, used without a server.
internal const val DOWNLOADS_ENDPOINT = "downloads://local/"

internal data class ProgressConflict(
    val localTitle: Title,
    val serverTitle: Title,
    val shouldPlayAfterResolve: Boolean = false,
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
    val artworkPath: String = "",
    val framePosition: Long = 0,
    val isAudio: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val updated: Long = 0,
    val version: Long = 0,
    val size: Long = 0,
) {
    val artworkCacheKey get() = "$id:$artworkPath:$framePosition"
    val searchableText =
        listOf(category, folder, name, fileTitle, artist, album, genre, year)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
}

internal fun JSONObject.toTitle() =
    Title(
        id = getString("ID"),
        name = optString("Title"),
        category = optString("Category"),
        folder = optString("Folder"),
        fileTitle = optString("FileTitle"),
        format = optString("Format"),
        artist = optString("Artist"),
        album = optString("Album"),
        year = optString("Year"),
        genre = optString("Genre"),
        track = optString("Track"),
        overview = optString("Overview"),
        artworkPath = optString("Art"),
        framePosition = optLong("FramePosition"),
        isAudio = optBoolean("Audio"),
        position = optLong("Position"),
        duration = optLong("Duration"),
        updated = optLong("Updated"),
        version = optLong("Version"),
        size = optLong("Size"),
    )

internal fun Title.toJson() =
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
        .put("Art", artworkPath)
        .put("FramePosition", framePosition)
        .put("Audio", isAudio)
        .put("Position", position)
        .put("Duration", duration)
        .put("Updated", updated)
        .put("Version", version)
        .put("Size", size)

internal fun List<Title>.matching(
    activeFilter: String,
    searchQuery: String,
    downloadedIds: Set<String> = emptySet(),
): List<Title> {
    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val matchedTitles =
        filter { title ->
            val matchesFilter =
                activeFilter == "All" ||
                    activeFilter == title.category ||
                    activeFilter == "Recent" &&
                    title.position > 0 ||
                    activeFilter == "Downloaded" &&
                    title.id in downloadedIds
            matchesFilter && normalizedQuery in title.searchableText
        }
    return if (activeFilter == "Recent") matchedTitles.sortedByDescending { it.updated } else matchedTitles
}

internal fun formatDurationClock(durationMillis: Long): String {
    val totalSeconds = durationMillis / 1000
    return String.format(Locale.ROOT, "%d:%02d:%02d", totalSeconds / 3600, totalSeconds / 60 % 60, totalSeconds % 60)
}

internal fun joinMetadataFields(vararg fields: String) = fields.filter(String::isNotBlank).distinct().joinToString("  ·  ")
