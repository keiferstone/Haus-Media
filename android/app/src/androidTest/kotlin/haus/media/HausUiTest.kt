package haus.media

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import haus.media.app.HausApp
import haus.media.data.progressWriteScope
import haus.media.model.DOWNLOADS_ENDPOINT
import haus.media.model.MOVIES_FILTER
import haus.media.model.SAMPLE_ENDPOINT
import haus.media.ui.screen.FilterStrip
import haus.media.ui.theme.HausTheme
import kotlinx.coroutines.launch
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
class HausUiTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun openSampleLibrary(isTv: Boolean): HausAndroidViewModel {
        val viewModel =
            composeRule.runOnIdle {
                ViewModelProvider(composeRule.activity)[HausAndroidViewModel::class.java].apply {
                    switchLibrary(SAMPLE_ENDPOINT)
                    onResume()
                }
            }
        composeRule.setContent { HausTheme(isTv) { HausApp(viewModel) } }
        composeRule.waitUntil(15000) { composeRule.onAllNodesWithText("6 titles").fetchSemanticsNodes().isNotEmpty() }
        return viewModel
    }

    private fun checkDownloadsBack(isTv: Boolean) {
        val viewModel =
            composeRule.runOnIdle {
                ViewModelProvider(composeRule.activity)[HausAndroidViewModel::class.java].apply {
                    switchLibrary(DOWNLOADS_ENDPOINT)
                }
            }
        composeRule.setContent { HausTheme(isTv) { HausApp(viewModel) } }
        val back = composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        val backBounds = back.getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithText("H A U S").getUnclippedBoundsInRoot()
        check(backBounds.right <= titleBounds.left)
        check(backBounds.right - backBounds.left >= 47.5.dp && backBounds.bottom - backBounds.top >= 47.5.dp)
        composeRule.onNodeWithText("Exit downloads").assertDoesNotExist()
        if (isTv) {
            back.performSemanticsAction(SemanticsActions.RequestFocus)
            back.performKeyInput { pressKey(Key.DirectionCenter) }
        } else {
            back.performClick()
        }
        composeRule.runOnIdle { check(viewModel.libraryEndpoint.isEmpty()) }
        composeRule.runOnIdle { viewModel.switchLibrary(DOWNLOADS_ENDPOINT) }
        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.runOnIdle { check(viewModel.libraryEndpoint.isEmpty()) }
    }

    @Test fun mobileDownloadsBack() = checkDownloadsBack(isTv = false)

    @Test fun televisionDownloadsBack() = checkDownloadsBack(isTv = true)

    @Test fun pullRefreshIndicatorOnlyAppearsForGesture() {
        val viewModel = openSampleLibrary(isTv = false)
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        progressWriteScope.launch {
            blocked.countDown()
            release.await(60, TimeUnit.SECONDS)
        }
        try {
            check(blocked.await(5, TimeUnit.SECONDS))
            val indicator = SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)
            composeRule.runOnIdle { viewModel.refresh() }
            composeRule.onNodeWithText("Updating library…").assertIsDisplayed()
            composeRule.onAllNodes(indicator).assertCountEquals(0)
            composeRule.onNodeWithText("Tidal Light").performTouchInput { swipeDown() }
            composeRule.waitUntil(5000) { viewModel.catalogState.value.isPullRefreshing }
            composeRule.onNode(indicator).assertIsDisplayed()
            composeRule.runOnIdle { viewModel.refresh() }
            composeRule.onNodeWithText("Updating library…").assertIsDisplayed()
            composeRule.onAllNodes(indicator).assertCountEquals(0)
        } finally {
            release.countDown()
        }
        composeRule.waitUntil(15000) { composeRule.onAllNodesWithText("6 titles").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun filterEdges() {
        val filterNames = listOf("All", "Recent", "Coast", "Mountains", "Night", "Documentaries")
        val selectedFilterState = mutableStateOf("All")
        val isTvState = mutableStateOf(false)
        composeRule.setContent {
            HausTheme(isTvState.value) {
                Box(Modifier.width(300.dp)) {
                    FilterStrip(filterNames, selectedFilterState.value) { selectedFilterState.value = it }
                }
            }
        }
        val filterRow = composeRule.onNode(hasScrollToIndexAction())

        fun checkEdges(marginDp: Int) {
            val rowBounds = filterRow.getUnclippedBoundsInRoot()
            val firstChip = composeRule.onNodeWithText("All")
            check(firstChip.getUnclippedBoundsInRoot().left >= rowBounds.left + marginDp.dp)
            filterRow.performScrollToIndex(filterNames.lastIndex)
            val lastChip = composeRule.onNodeWithText(filterNames.last()).assertIsDisplayed()
            lastChip.performClick()
            composeRule.waitForIdle()
            check(
                lastChip.getUnclippedBoundsInRoot().right <= rowBounds.right - marginDp.dp,
            ) { "Last ${lastChip.getUnclippedBoundsInRoot()} in $rowBounds" }
            filterRow.performScrollToIndex(0)
            firstChip.assertIsDisplayed()
            check(firstChip.getUnclippedBoundsInRoot().left >= rowBounds.left + marginDp.dp)
        }
        checkEdges(15)
        composeRule.runOnIdle {
            isTvState.value = true
            selectedFilterState.value = "All"
        }
        checkEdges(10)
    }

    private fun checkFolderMenu(isTv: Boolean) {
        val selected = mutableStateOf("All")
        val filters = listOf("All", MOVIES_FILTER, "folder:Movies", "folder:Documentaries")
        composeRule.setContent {
            HausTheme(isTv) {
                Box(Modifier.width(360.dp)) {
                    FilterStrip(filters, selected.value) { selected.value = it }
                }
            }
        }
        composeRule.onAllNodesWithText("Movies").assertCountEquals(1)
        val folders = composeRule.onNodeWithText("Folders")
        if (isTv) {
            folders.performSemanticsAction(SemanticsActions.RequestFocus)
            folders.performKeyInput { pressKey(Key.DirectionCenter) }
        } else {
            folders.performClick()
        }
        composeRule.onNodeWithText("Documentaries").assertIsDisplayed().performClick()
        composeRule.runOnIdle { check(selected.value == "folder:Documentaries") }
        composeRule.onNodeWithText("Folders: Documentaries").assertExists()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        composeRule.onNodeWithText("Movies").performClick()
        composeRule.runOnIdle { check(selected.value == MOVIES_FILTER) }
        composeRule.onNodeWithText("Folders").assertExists()
    }

    @Test fun mobileFolderMenu() = checkFolderMenu(isTv = false)

    @Test fun televisionFolderMenu() = checkFolderMenu(isTv = true)

    @Test fun mobileSearchAndDetails() {
        openSampleLibrary(isTv = false)
        val settingsBounds = composeRule.onNodeWithContentDescription("Settings").getUnclippedBoundsInRoot()
        val castBounds = composeRule.onNodeWithContentDescription("Cast").getUnclippedBoundsInRoot()
        for (buttonBounds in listOf(settingsBounds, castBounds)) {
            check(buttonBounds.right - buttonBounds.left >= 47.5.dp && buttonBounds.bottom - buttonBounds.top >= 47.5.dp)
        }
        check(castBounds.left == settingsBounds.right) { "Unexpected action gap: ${castBounds.left - settingsBounds.right}" }
        composeRule.onNode(hasSetTextAction()).performTextInput("amber")
        composeRule.onNodeWithText("1 title").assertExists()
        composeRule.onNodeWithText("Amber Valley").performTouchInput { longClick() }
        composeRule.onNodeWithText("A 40-second", substring = true).assertExists()
        composeRule.onNode(hasText("Play") and hasAnyAncestor(isDialog())).assertExists()
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        composeRule.waitUntil(5000) { composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        composeRule.onNodeWithText("1 title").assertExists()
        composeRule.onNodeWithContentDescription("Clear").performClick()
        composeRule.onNodeWithText("6 titles").assertExists()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithText("Privacy policy").performClick()
        composeRule.onNodeWithText("Haus Media privacy policy", substring = true).assertExists()
    }

    @Test fun samplePlaybackAndResume() {
        val viewModel = openSampleLibrary(isTv = false)

        fun openTidalLightAndPause() {
            composeRule.onNodeWithText("Tidal Light").performClick()
            composeRule.waitUntil(20000) { viewModel.activePlayback?.isSeekable == true }
            composeRule.onNodeWithContentDescription("Pause").performClick()
            composeRule.waitUntil(5000) { viewModel.activePlayback?.isPaused == true }
        }
        openTidalLightAndPause()
        composeRule.runOnIdle { viewModel.activePlayback!!.seekTo(0) }
        composeRule.onNodeWithContentDescription("Forward 30 seconds").performClick()
        composeRule.onNodeWithContentDescription("Rewind 10 seconds").performClick()
        composeRule.runOnIdle { check(viewModel.activePlayback!!.positionMillis == 20000L) }
        composeRule.onNodeWithContentDescription("Back to library").performClick()
        composeRule.waitUntil(10000) {
            viewModel.catalogState.value.titles
                .first()
                .position == 20000L
        }
        composeRule.onNodeWithText("Recent").performClick()
        composeRule.onNodeWithText("Tidal Light").assertExists()
        openTidalLightAndPause()
        composeRule.runOnIdle {
            check(viewModel.activePlayback!!.title.position == 20000L)
            viewModel.closePlayer()
        }
        composeRule.waitUntil(10000) { composeRule.onAllNodesWithText("Tidal Light").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Tidal Light").performTouchInput { longClick() }
        composeRule.onNodeWithText("Start from beginning").performScrollTo().performClick()
        composeRule.waitUntil(20000) { viewModel.activePlayback?.isSeekable == true }
        composeRule.runOnIdle {
            check(viewModel.activePlayback!!.title.position == 0L)
            viewModel.activePlayback!!.seekTo(0)
            viewModel.closePlayer()
        }
    }

    private fun checkOpeningPlayer(isTv: Boolean) {
        val viewModel = openSampleLibrary(isTv)
        if (isTv) {
            composeRule.onNodeWithText("Tidal Light").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        } else {
            composeRule.onNodeWithText("Tidal Light").performClick()
        }
        composeRule.waitUntil(20000) { viewModel.activePlayback?.isReady == true }
        val playback = checkNotNull(viewModel.activePlayback)
        composeRule.runOnIdle {
            playback.areControlsVisible = false
            playback.isReady = false
        }
        composeRule.onNodeWithText("Opening…").assertIsDisplayed()
        composeRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
            .assertIsDisplayed()
        val back = composeRule.onNodeWithContentDescription("Back to library").assertIsDisplayed()
        if (isTv) back.assertIsFocused()
        composeRule.onNodeWithContentDescription("Pause").assertDoesNotExist()
        composeRule.runOnIdle {
            playback.areControlsVisible = true
            playback.isReady = true
        }
        composeRule.onNodeWithText("Opening…").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Pause").assertIsDisplayed()
        composeRule.runOnIdle { playback.isReady = false }
        if (isTv) {
            back.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        } else {
            back.performClick()
        }
        composeRule.waitUntil(15000) { composeRule.onAllNodesWithText("6 titles").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun mobileOpeningPlayer() = checkOpeningPlayer(isTv = false)

    @Test fun televisionOpeningPlayer() = checkOpeningPlayer(isTv = true)

    @Test fun castSheet() {
        openSampleLibrary(isTv = false)
        composeRule.onNodeWithContentDescription("Cast").performClick()
        composeRule.onNodeWithText("Cast to").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("6 titles").assertExists()
    }

    @Test fun openInVlcConfirmation() {
        val viewModel = openSampleLibrary(isTv = false)
        composeRule.onNodeWithText("Tidal Light").performTouchInput { longClick() }
        composeRule.onNodeWithText("Open in VLC").performScrollTo().performClick()
        composeRule.onNodeWithText("VLC manages its own playback progress", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("device credential", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.runOnIdle { check(viewModel.activePlayback == null) }
        composeRule.onNodeWithText("Open in VLC").assertExists()
    }

    @Test fun openInVlcWhenNotInstalled() {
        assumeFalse(isVlcInstalled())
        openSampleLibrary(isTv = false)
        composeRule.onNodeWithText("Tidal Light").performTouchInput { longClick() }
        composeRule.onNodeWithText("Open in VLC").performScrollTo().performClick()
        composeRule.onAllNodes(hasText("Open in VLC") and hasClickAction()).onLast().performClick()
        composeRule.waitUntil(10000) {
            composeRule.onAllNodesWithText("VLC could not be opened", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("VLC could not be opened", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun openSampleInVlc() {
        assumeTrue(isVlcInstalled())
        openSampleLibrary(isTv = false)
        composeRule.onNodeWithText("Tidal Light").performTouchInput { longClick() }
        composeRule.onNodeWithText("Open in VLC").performScrollTo().performClick()
        composeRule.onAllNodes(hasText("Open in VLC") and hasClickAction()).onLast().performClick()
        assertVlcPlaying()
    }

    @Test fun playerOpenInVlcWhenNotInstalled() {
        assumeFalse(isVlcInstalled())
        val viewModel = openSampleLibrary(isTv = false)
        composeRule.onNodeWithText("Tidal Light").performClick()
        composeRule.waitUntil(20000) { viewModel.activePlayback?.isSeekable == true }
        val playback = checkNotNull(viewModel.activePlayback)
        composeRule.onNodeWithContentDescription("Pause").performClick()
        composeRule.waitUntil(5000) { playback.isPaused }
        composeRule.onNodeWithContentDescription("Title options").performClick()
        composeRule.onNodeWithText("Open in VLC").performScrollTo().performClick()
        composeRule.onAllNodes(hasText("Open in VLC") and hasClickAction()).onLast().performClick()
        composeRule.waitUntil(10000) {
            composeRule.onAllNodesWithText("VLC could not be opened", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.runOnIdle {
            check(viewModel.activePlayback === playback && playback.isPaused && !playback.isClosed)
            viewModel.closePlayer()
        }
    }

    @Test fun openPlayerInVlc() {
        assumeTrue(isVlcInstalled())
        val viewModel = openSampleLibrary(isTv = false)
        composeRule.onNodeWithText("Tidal Light").performClick()
        composeRule.waitUntil(20000) { viewModel.activePlayback?.isSeekable == true }
        val playback = checkNotNull(viewModel.activePlayback)
        composeRule.onNodeWithContentDescription("Pause").performClick()
        composeRule.waitUntil(5000) { playback.isPaused }
        composeRule.onNodeWithContentDescription("Title options").performClick()
        composeRule.onNodeWithText("Open in VLC").performScrollTo().performClick()
        composeRule.onAllNodes(hasText("Open in VLC") and hasClickAction()).onLast().performClick()
        assertVlcPlaying()
        composeRule.runOnIdle { check(playback.isClosed && viewModel.activePlayback == null) }
    }

    private fun assertVlcPlaying() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.elapsedRealtime() + 15000
        var isVlcVisible = false
        while (!isVlcVisible && SystemClock.elapsedRealtime() < deadline) {
            isVlcVisible = automation.rootInActiveWindow?.packageName == "org.videolan.vlc"
            if (!isVlcVisible) Thread.sleep(100)
        }
        check(isVlcVisible)
        var isPlaying = false
        while (!isPlaying && SystemClock.elapsedRealtime() < deadline) {
            val sessions =
                ParcelFileDescriptor
                    .AutoCloseInputStream(automation.executeShellCommand("dumpsys media_session"))
                    .bufferedReader()
                    .use { it.readText() }
            val vlcSession = sessions.substringAfter("VLC org.videolan.vlc/VLC/", "")
            val state = vlcSession.lineSequence().firstOrNull { it.trimStart().startsWith("state=PlaybackState") }
            isPlaying = state?.contains("state=PLAYING(3)") == true
            if (!isPlaying) Thread.sleep(100)
        }
        check(isPlaying) { "VLC did not start playing the sample" }
    }

    private fun isVlcInstalled(): Boolean {
        val packages =
            ParcelFileDescriptor
                .AutoCloseInputStream(
                    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm list packages org.videolan.vlc"),
                ).bufferedReader()
                .use { it.readText() }
        return packages.contains("package:org.videolan.vlc")
    }

    @Test fun playerOptionsSheet() {
        val viewModel = openSampleLibrary(isTv = false)
        composeRule.onNodeWithText("Tidal Light").performClick()
        composeRule.waitUntil(20000) { viewModel.activePlayback?.isSeekable == true }
        composeRule.onNodeWithContentDescription("Pause").performClick()
        composeRule.waitUntil(5000) { viewModel.activePlayback?.isPaused == true }
        composeRule.runOnIdle { viewModel.activePlayback!!.seekTo(20000) }
        composeRule.onNodeWithContentDescription("Title options").performClick()
        composeRule.onNodeWithText("Start from beginning").performClick()
        composeRule.runOnIdle {
            check(viewModel.activePlayback!!.positionMillis == 0L)
            check(!viewModel.activePlayback!!.isPaused)
            viewModel.closePlayer()
        }
    }

    @Test fun televisionDetailsSheet() {
        val viewModel = openSampleLibrary(isTv = true)
        val firstTitle = viewModel.catalogState.value.titles[0]
        val expectedActionLabel = if (firstTitle.position > 0) "Resume" else "Play"
        composeRule.onNodeWithText("Tidal Light").performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.onNode(hasText(expectedActionLabel) and hasAnyAncestor(isDialog())).assertIsFocused()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitUntil(5000) { composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        composeRule.onNodeWithText("Tidal Light").assertIsFocused()
    }

    @Test fun televisionFocusAndRemote() {
        val viewModel = openSampleLibrary(isTv = true)
        composeRule.onNodeWithContentDescription("Cast").assertDoesNotExist()
        composeRule.onNodeWithText("Tidal Light").assertIsFocused()
        composeRule.onNodeWithText("Tidal Light").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.onNodeWithText("Amber Valley").assertIsFocused()
        composeRule.onNodeWithText("Amber Valley").performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.onNodeWithText("Tidal Light").assertIsFocused()
        composeRule.onNodeWithText("Tidal Light").performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitUntil(20000) { viewModel.activePlayback?.isSeekable == true }
        composeRule.onNodeWithContentDescription("Pause").assertIsFocused()
        composeRule.runOnIdle {
            // A saved position plus the 30-second skip can end this 40-second sample.
            viewModel.activePlayback!!.seekTo(0)
            viewModel.activePlayback!!.areControlsVisible = false
        }
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.runOnIdle { check(viewModel.activePlayback!!.positionMillis >= 30000L) }
        composeRule
            .onNodeWithContentDescription("Pause")
            .assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitUntil(5000) { viewModel.activePlayback?.isPaused == true }
        composeRule.runOnIdle {
            viewModel.activePlayback!!.seekTo(0)
            viewModel.closePlayer()
        }
        composeRule.waitUntil(10000) { composeRule.onAllNodesWithText("Tidal Light").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Tidal Light").assertIsFocused()
    }
}
