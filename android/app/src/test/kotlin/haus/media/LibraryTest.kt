package haus.media

import haus.media.data.Download
import haus.media.data.SyncAction
import haus.media.data.reconcileProgress
import haus.media.model.Title
import haus.media.model.formatDurationClock
import haus.media.model.joinMetadataFields
import haus.media.model.matching
import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val songTitle =
        Title(
            id = "1",
            name = "Red",
            category = "Music",
            artist = "Juniper",
            album = "Routes",
            year = "2017",
            genre = "Folk",
            isAudio = true,
            position = 10000,
            updated = 11,
        )
    private val movieTitle =
        Title(
            id = "2",
            name = "Blue",
            category = "Movies",
            folder = "Season 2",
            fileTitle = "untagged",
            position = 8000,
            updated = 20,
        )
    private val sampleTitles = listOf(songTitle, movieTitle, Title(id = "3", name = "Green", category = "Music", updated = 99))

    @Test fun recentUsesLatestUnfinishedBookmark() {
        assertEquals(listOf(movieTitle, songTitle), sampleTitles.matching("Recent", ""))
        assertEquals(listOf(songTitle), sampleTitles.matching("Recent", " JUNIPER "))
    }

    @Test fun searchRespectsActiveCategoryAndMetadata() {
        for (searchTerm in listOf("routes", "FOLK", "2017", "Juniper")) {
            assertEquals(listOf(songTitle), sampleTitles.matching("Music", searchTerm))
        }
        assertTrue(sampleTitles.matching("Music", "blue").isEmpty())
        assertEquals(listOf(movieTitle), sampleTitles.matching("All", "untagged"))
        assertEquals(listOf(movieTitle), sampleTitles.matching("All", "season"))
    }

    @Test fun offlineProgressAsksOnlyWhenBothSidesChanged() {
        val localTitle = movieTitle.copy(position = 5000, version = 3)
        val serverTitle = movieTitle.copy(position = 9000, version = 4)
        assertEquals(SyncAction.PULL, reconcileProgress(Download(localTitle), serverTitle))
        assertEquals(SyncAction.PUSH, reconcileProgress(Download(localTitle, isDirty = true), serverTitle.copy(version = 3)))
        assertEquals(SyncAction.ASK, reconcileProgress(Download(localTitle, isDirty = true), serverTitle))
        assertEquals(SyncAction.PULL, reconcileProgress(Download(localTitle, isDirty = true), serverTitle.copy(position = 5000)))
    }

    @Test fun previewChangesInvalidateOnlyGeneratedArtwork() {
        val movie = movieTitle.copy(artworkPath = "cover")
        assertEquals(movie.artworkCacheKey, movie.copy(position = 9000).artworkCacheKey)
        assertNotEquals(movie.artworkCacheKey, movie.copy(framePosition = 9000).artworkCacheKey)
    }

    @Test fun downloadedFilter() {
        assertEquals(listOf(movieTitle), sampleTitles.matching("Downloaded", "", setOf("2")))
    }

    @Test fun durationAndLabels() {
        assertEquals("1:02:03", formatDurationClock(3723000))
        assertEquals("Routes  ·  Folk", joinMetadataFields("Routes", "", "Routes", "Folk"))
    }
}
