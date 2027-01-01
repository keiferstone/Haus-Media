package haus.media

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val song =
        Title(
            "1",
            "Red",
            "Music",
            artist = "Juniper",
            album = "Routes",
            year = "2017",
            genre = "Folk",
            audio = true,
            position = 10000,
            updated = 11,
        )
    private val movie =
        Title(
            "2",
            "Blue",
            "Movies",
            folder = "Season 2",
            fileTitle = "untagged",
            position = 8000,
            updated = 20,
        )
    private val items = listOf(song, movie, Title("3", "Green", "Music", updated = 99))

    @Test fun recentUsesLatestUnfinishedBookmark() {
        assertEquals(listOf(movie, song), items.matching("Recent", ""))
        assertEquals(listOf(song), items.matching("Recent", " JUNIPER "))
    }

    @Test fun searchRespectsActiveCategoryAndMetadata() {
        for (term in listOf("routes", "FOLK", "2017", "Juniper")) {
            assertEquals(listOf(song), items.matching("Music", term))
        }
        assertTrue(items.matching("Music", "blue").isEmpty())
        assertEquals(listOf(movie), items.matching("All", "untagged"))
        assertEquals(listOf(movie), items.matching("All", "season"))
        assertTrue(song.music)
        assertFalse(song.copy(format = "m4b").music)
        assertFalse(song.copy(category = "Audiobooks").music)
    }

    @Test fun offlineProgressAsksOnlyWhenBothSidesChanged() {
        val title = movie.copy(position = 5000, version = 3)
        val server = movie.copy(position = 9000, version = 4)
        assertEquals(Sync.PULL, reconcile(Download(title, 1), server))
        assertEquals(Sync.PUSH, reconcile(Download(title, 1, dirty = true), server.copy(version = 3)))
        assertEquals(Sync.ASK, reconcile(Download(title, 1, dirty = true), server))
        assertEquals(Sync.PULL, reconcile(Download(title, 1, dirty = true), server.copy(position = 5000)))
    }

    @Test fun downloadedFilter() {
        assertEquals(listOf(movie), items.matching("Downloaded", "", setOf("2")))
    }

    @Test fun durationAndLabels() {
        assertEquals("1:02:03", clock(3723000))
        assertEquals("Routes  ·  Folk", describe("Routes", "", "Routes", "Folk"))
    }
}
