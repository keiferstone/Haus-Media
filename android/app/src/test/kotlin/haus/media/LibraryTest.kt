package haus.media

import haus.media.data.Download
import haus.media.data.SyncAction
import haus.media.data.reconcileProgress
import haus.media.model.BrowseEntry
import haus.media.model.Title
import haus.media.model.alphabetGroup
import haus.media.model.browseEntries
import haus.media.model.collectionEntries
import haus.media.model.createCatalogState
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
        assertTrue(listOf(movieTitle.copy(position = 100, duration = 100)).matching("Recent", "").isEmpty())
    }

    @Test fun searchRespectsActiveCategoryAndMetadata() {
        for (searchTerm in listOf("routes", "FOLK", "2017", "Juniper")) {
            assertEquals(listOf(songTitle), sampleTitles.matching("folder:Music", searchTerm))
        }
        assertTrue(sampleTitles.matching("folder:Music", "blue").isEmpty())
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

    @Test fun browseGroupsSeriesAndAlbumsWithoutMixingFolders() {
        val first =
            Title(
                id = "s1",
                name = "Episode 10",
                category = "TV",
                folder = "TV/Ridge/Season 2",
                showTitle = "Ridge",
                season = "2",
                episode = "10",
            )
        val second = first.copy(id = "s2", name = "Episode 2", season = "02", episode = "2")
        val otherShow = first.copy(id = "s3", folder = "TV/Other/Ridge/Season 2")
        val track10 = songTitle.copy(id = "a1", folder = "Music/Juniper/Routes", track = "10")
        val track2 = track10.copy(id = "a2", track = "2")
        val unknown = songTitle.copy(id = "a3", folder = "", album = "")
        val entries = browseEntries(listOf(first, second, otherShow, track10, track2, unknown, movieTitle), true)
        val series = entries.filterIsInstance<BrowseEntry.Collection>().filter { it.name == "Ridge" }
        assertEquals(2, series.size)
        val season = collectionEntries(series.first { it.titles.size == 2 }, null).single() as BrowseEntry.Season
        assertEquals(
            listOf("s2", "s1"),
            collectionEntries(
                series.first {
                    it.titles.size == 2
                },
                season.number,
            ).map { (it as BrowseEntry.Media).title.id },
        )
        val album = entries.filterIsInstance<BrowseEntry.Collection>().single { it.name == "Routes" }
        assertEquals(listOf("a2", "a1"), collectionEntries(album, null).map { (it as BrowseEntry.Media).title.id })
        assertTrue(entries.filterIsInstance<BrowseEntry.Media>().any { it.title.id == "a3" })
    }

    @Test fun seriesAtLibraryRootGroupsAcrossSeasonFolders() {
        val first = movieTitle.copy(id = "s1", category = "Season 1", folder = "Season 1", showTitle = "Ridge", season = "1")
        val second = first.copy(id = "s2", category = "Season 2", folder = "Season 2", season = "2")
        val collection = browseEntries(listOf(first, second), true).single() as BrowseEntry.Collection
        assertEquals(listOf("1", "2"), collectionEntries(collection, null).map { (it as BrowseEntry.Season).number })
    }

    @Test fun albumOrdersTracksWithinEachDisc() {
        val first = songTitle.copy(id = "a1", folder = "Music/Juniper/Routes/Disc 1", track = "2")
        val second = first.copy(id = "a2", folder = "Music/Juniper/Routes/Disc 2", track = "1")
        val album = browseEntries(listOf(second, first), true).single() as BrowseEntry.Collection
        assertEquals(listOf("a1", "a2"), collectionEntries(album, null).map { (it as BrowseEntry.Media).title.id })
    }

    @Test fun directoryFiltersIncludeMixedMediaAndRespectSearch() {
        val episode = movieTitle.copy(id = "episode", category = "Family", showTitle = "Ridge", season = "2", episode = "4")
        val song = songTitle.copy(category = "Family")
        val titles = listOf(song, movieTitle.copy(category = "All"), episode, movieTitle.copy(id = "other", category = "family"))
        assertEquals(listOf("All", "Recent", "folder:All", "folder:Family", "folder:family"), createCatalogState(titles).filters)
        assertEquals(listOf(episode, song), titles.matching("folder:Family", ""))
        assertEquals(listOf(episode), titles.matching("folder:Family", "ridge"))
        assertEquals(1, titles.matching("folder:All", "").size)
        assertEquals(4, titles.matching("All", "").size)
    }

    @Test fun alphabeticGroupsUseNaturalOrderAndKeepSymbolsLast() {
        val titles =
            listOf(
                movieTitle.copy(id = "1", name = "10 Things"),
                movieTitle.copy(id = "2", name = "Alpha 10"),
                movieTitle.copy(id = "3", name = "Alpha 2"),
                movieTitle.copy(id = "4", name = "Écho"),
            )
        assertEquals(listOf("3", "2", "4", "1"), titles.matching("All", "").map { it.id })
        assertEquals("E", alphabetGroup("Écho"))
        assertEquals("#", alphabetGroup("10 Things"))
    }
}
