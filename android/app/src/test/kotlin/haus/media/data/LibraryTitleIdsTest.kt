package haus.media.data

import haus.media.model.DOWNLOADS_ENDPOINT
import haus.media.model.SAMPLE_ENDPOINT
import haus.media.model.Title
import org.junit.Assert.*
import org.junit.Test

class LibraryTitleIdsTest {
    private val first = "http://192.168.1.8:8098/device/first-token/"
    private val second = "http://192.168.1.9:8098/device/second-token/"
    private val fileId = "a".repeat(64)
    private val firstId = LibraryTitleIds(first).localId(fileId)
    private val secondId = LibraryTitleIds(second).localId(fileId)

    @Test fun downloadIdentitySurvivesRestartButCannotBeUsedByAnotherConnection() {
        assertEquals(firstId, LibraryTitleIds(first).localId(fileId))
        assertNotEquals(firstId, secondId)
        assertFalse(firstId.contains("first-token"))
        assertFalse(firstId.contains('/'))
        assertEquals(fileId, LibraryTitleIds(first).serverId(firstId))
        assertThrows(IllegalArgumentException::class.java) { LibraryTitleIds(second).serverId(firstId) }
        val reconnected = first.replace("first-token", "new-token")
        assertFalse(LibraryTitleIds(reconnected).owns(firstId))
    }

    @Test fun identicalPathsKeepIndependentOfflineFilesAndProgress() {
        val movie = Title(firstId, "Movie", "Movies", position = 42000)
        val saved =
            mapOf(
                firstId to Download(movie, isDirty = true, isDone = true),
                secondId to Download(movie.copy(id = secondId, position = 1000), isDone = true),
                fileId to Download(movie.copy(id = fileId), isDirty = true, isDone = true),
            )
        assertEquals(setOf(firstId), saved.forLibrary(first).keys)
        assertEquals(setOf(secondId), saved.forLibrary(second).keys)
        val secondDownload = saved.forLibrary(second).getValue(secondId)
        assertEquals(1000L, secondDownload.title.position)
        assertFalse(secondDownload.isDirty)
        assertTrue(saved.forLibrary(SAMPLE_ENDPOINT).isEmpty())
        assertEquals(saved, saved.forLibrary(DOWNLOADS_ENDPOINT))
        assertEquals(saved, saved.forLibrary(""))
        assertTrue((saved - secondId).forLibrary(second).isEmpty())
    }

    @Test fun serverCannotSupplyAPathOrAnotherLibrarysLocalId() {
        for (invalid in listOf("", "../file", firstId)) {
            assertThrows(IllegalArgumentException::class.java) { LibraryTitleIds(second).localId(invalid) }
        }
    }
}
