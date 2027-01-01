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
    val kind: String = "",
    val artist: String = "",
    val album: String = "",
    val year: String = "",
    val genre: String = "",
    val track: String = "",
    val showTitle: String = "",
    val season: String = "",
    val episode: String = "",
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
    val isShow get() = !isAudio && (kind == "episodedetails" || showTitle.isNotBlank())
    val searchableText =
        listOf(category, folder, name, fileTitle, artist, album, genre, year, showTitle, season, episode)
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
        kind = optString("Kind"),
        artist = optString("Artist"),
        album = optString("Album"),
        year = optString("Year"),
        genre = optString("Genre"),
        track = optString("Track"),
        showTitle = optString("ShowTitle"),
        season = optString("Season"),
        episode = optString("Episode"),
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
        .put("Kind", kind)
        .put("Artist", artist)
        .put("Album", album)
        .put("Year", year)
        .put("Genre", genre)
        .put("Track", track)
        .put("ShowTitle", showTitle)
        .put("Season", season)
        .put("Episode", episode)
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
                    activeFilter == FOLDER_FILTER + title.category ||
                    activeFilter == MOVIES_FILTER &&
                    !title.isAudio &&
                    !title.isShow ||
                    activeFilter == SHOWS_FILTER &&
                    title.isShow ||
                    activeFilter == MUSIC_FILTER &&
                    title.isAudio ||
                    activeFilter == "Recent" &&
                    title.position > 0 &&
                    (title.duration <= 0 || title.position < title.duration) ||
                    activeFilter == "Downloaded" &&
                    title.id in downloadedIds
            matchesFilter && normalizedQuery in title.searchableText
        }
    return if (activeFilter == "Recent") {
        matchedTitles.sortedByDescending { it.updated }
    } else {
        matchedTitles.sortedWith { a, b ->
            compareBrowseNames(a.name, b.name).takeIf { it != 0 } ?: a.id.compareTo(b.id)
        }
    }
}

internal fun formatDurationClock(durationMillis: Long): String {
    val totalSeconds = durationMillis / 1000
    return String.format(Locale.ROOT, "%d:%02d:%02d", totalSeconds / 3600, totalSeconds / 60 % 60, totalSeconds % 60)
}

internal fun joinMetadataFields(vararg fields: String) = fields.filter(String::isNotBlank).distinct().joinToString("  ·  ")
