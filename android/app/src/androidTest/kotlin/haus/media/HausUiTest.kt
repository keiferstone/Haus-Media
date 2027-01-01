package haus.media

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import haus.media.app.HausApp
import haus.media.model.DOWNLOADS_ENDPOINT
import haus.media.model.SAMPLE_ENDPOINT
import haus.media.ui.screen.FilterStrip
import haus.media.ui.theme.HausTheme
import org.junit.Rule
import org.junit.Test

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

    private fun checkDownloadsClose(isTv: Boolean) {
        val viewModel =
            composeRule.runOnIdle {
                ViewModelProvider(composeRule.activity)[HausAndroidViewModel::class.java].apply {
                    switchLibrary(DOWNLOADS_ENDPOINT)
                }
            }
        composeRule.setContent { HausTheme(isTv) { HausApp(viewModel) } }
        val close = composeRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        val closeBounds = close.getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithText("H A U S").getUnclippedBoundsInRoot()
        check(closeBounds.right <= titleBounds.left)
        check(closeBounds.right - closeBounds.left >= 47.5.dp && closeBounds.bottom - closeBounds.top >= 47.5.dp)
        composeRule.onNodeWithText("Exit downloads").assertDoesNotExist()
        close.performClick()
        composeRule.onNodeWithText("Connect your library").assertIsDisplayed()
        composeRule.runOnIdle { viewModel.switchLibrary(DOWNLOADS_ENDPOINT) }
        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        composeRule.runOnIdle { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithText("Connect your library").assertIsDisplayed()
    }

    @Test fun mobileDownloadsClose() = checkDownloadsClose(isTv = false)

    @Test fun televisionDownloadsClose() = checkDownloadsClose(isTv = true)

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

    @Test fun castSheet() {
        openSampleLibrary(isTv = false)
        composeRule.onNodeWithContentDescription("Cast").performClick()
        composeRule.onNodeWithText("Cast to").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("6 titles").assertExists()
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
