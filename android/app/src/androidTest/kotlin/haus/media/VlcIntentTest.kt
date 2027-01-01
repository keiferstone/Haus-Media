package haus.media

import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import haus.media.model.Title
import haus.media.platform.vlcViewIntent
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class VlcIntentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sharesOnlySelectedLocalFile() {
        val sampleDirectory = File(context.cacheDir, "samples").apply { mkdirs() }
        val downloadsDirectory = requireNotNull(context.getExternalFilesDir("downloads"))
        for (directory in listOf(sampleDirectory, downloadsDirectory)) {
            val file = File.createTempFile("vlc-test-", ".mp4", directory)
            try {
                file.writeText("test media")
                val intent = vlcViewIntent(context, Title("test", "Test title", "Video"), Uri.fromFile(file))
                assertEquals(Intent.ACTION_VIEW, intent.action)
                assertEquals("org.videolan.vlc", intent.`package`)
                assertEquals("video/*", intent.type)
                assertEquals("content", intent.data?.scheme)
                assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
                val sharedContent = context.contentResolver.openInputStream(requireNotNull(intent.data))
                assertEquals("test media", requireNotNull(sharedContent).bufferedReader().use { it.readText() })
                assertFalse(intent.hasExtra("position"))
            } finally {
                file.delete()
            }
        }
        val outsideFile = File(context.cacheDir, "outside.mp4")
        assertThrows(IllegalArgumentException::class.java) {
            vlcViewIntent(context, Title("test", "Test title", "Video"), Uri.fromFile(outsideFile))
        }
    }

    @Test fun streamsAudioWithoutChangingProgress() {
        val uri = Uri.parse("http://localhost/device/example/media/1")
        val intent = vlcViewIntent(context, Title("test", "Audio title", "Music", isAudio = true), uri)
        assertEquals(uri, intent.data)
        assertEquals("audio/*", intent.type)
        assertEquals("Audio title", intent.getStringExtra("title"))
        assertFalse(intent.hasExtra("position"))
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
