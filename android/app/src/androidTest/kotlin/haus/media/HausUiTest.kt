package haus.media

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class HausUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun library(tv: Boolean): HausModel {
        val model =
            ui.runOnIdle {
                ViewModelProvider(ui.activity)[HausModel::class.java].apply {
                    switchLibrary(SAMPLE)
                    resume()
                }
            }
        ui.setContent { HausTheme(tv) { HausApp(model) } }
        ui.waitUntil(15000) { ui.onAllNodesWithText("6 titles").fetchSemanticsNodes().isNotEmpty() }
        return model
    }

    @Test fun filterEdges() {
        val filters = listOf("All", "Recent", "Coast", "Mountains", "Night", "Documentaries")
        val selected = androidx.compose.runtime.mutableStateOf("All")
        val tv = androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            HausTheme(tv.value) {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier
                        .width(300.dp),
                ) {
                    FilterStrip(filters, selected.value) { selected.value = it }
                }
            }
        }
        val row = ui.onNode(hasScrollToIndexAction())

        fun checkEdges(margin: Int) {
            val bounds = row.getUnclippedBoundsInRoot()
            val first = ui.onNodeWithText("All")
            check(first.getUnclippedBoundsInRoot().left >= bounds.left + margin.dp)
            row.performScrollToIndex(filters.lastIndex)
            val last = ui.onNodeWithText(filters.last()).assertIsDisplayed()
            last.performClick()
            ui.waitForIdle()
            check(
                last.getUnclippedBoundsInRoot().right <= bounds.right - margin.dp,
            ) { "Last ${last.getUnclippedBoundsInRoot()} in $bounds" }
            row.performScrollToIndex(0)
            first.assertIsDisplayed()
            check(first.getUnclippedBoundsInRoot().left >= bounds.left + margin.dp)
        }
        checkEdges(15)
        ui.runOnIdle {
            tv.value = true
            selected.value = "All"
        }
        checkEdges(10)
    }

    @Test fun mobileSearchAndDetails() {
        library(false)
        val settings = ui.onNodeWithContentDescription("Settings").getUnclippedBoundsInRoot()
        val cast = ui.onNodeWithContentDescription("Cast").getUnclippedBoundsInRoot()
        for (button in listOf(settings, cast)) {
            check(button.right - button.left >= 47.5.dp && button.bottom - button.top >= 47.5.dp)
        }
        check(cast.left == settings.right) { "Unexpected action gap: ${cast.left - settings.right}" }
        ui.onNode(hasSetTextAction()).performTextInput("amber")
        ui.onNodeWithText("1 title").assertExists()
        ui.onNodeWithText("Amber Valley").performTouchInput { longClick() }
        ui.onNodeWithText("A 40-second", substring = true).assertExists()
        ui.onNode(hasText("Play") and hasAnyAncestor(isDialog())).assertExists()
        ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        ui.waitUntil(5000) { ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithText("1 title").assertExists()
        ui.onNodeWithContentDescription("Clear").performClick()
        ui.onNodeWithText("6 titles").assertExists()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Privacy policy").performClick()
        ui.onNodeWithText("Haus Media privacy policy", substring = true).assertExists()
    }

    @Test fun samplePlaybackAndResume() {
        val model = library(false)

        fun open() {
            ui.onNodeWithText("Tidal Light").performClick()
            ui.waitUntil(20000) { model.player?.seekable == true }
            ui.onNodeWithContentDescription("Pause").performClick()
            ui.waitUntil(5000) { model.player?.paused == true }
        }
        open()
        ui.runOnIdle { model.player!!.jump(0) }
        ui.onNodeWithContentDescription("Forward 30 seconds").performClick()
        ui.onNodeWithContentDescription("Rewind 10 seconds").performClick()
        ui.runOnIdle { check(model.player!!.position == 20000L) }
        ui.onNodeWithContentDescription("Back to library").performClick()
        ui.waitUntil(10000) {
            model.state.value.titles
                .first()
                .position == 20000L
        }
        ui.onNodeWithText("Recent").performClick()
        ui.onNodeWithText("Tidal Light").assertExists()
        open()
        ui.runOnIdle {
            check(model.player!!.title.position == 20000L)
            model.closePlayer()
        }
        ui.waitUntil(10000) { ui.onAllNodesWithText("Tidal Light").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Tidal Light").performTouchInput { longClick() }
        ui.onNodeWithText("Start from beginning").performScrollTo().performClick()
        ui.waitUntil(20000) { model.player?.seekable == true }
        ui.runOnIdle {
            check(model.player!!.title.position == 0L)
            model.player!!.jump(0)
            model.closePlayer()
        }
    }

    @Test fun castSheet() {
        library(false)
        ui.onNodeWithContentDescription("Cast").performClick()
        ui.onNodeWithText("Cast to").assertExists()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("6 titles").assertExists()
    }

    @Test fun playerOptionsSheet() {
        val model = library(false)
        ui.onNodeWithText("Tidal Light").performClick()
        ui.waitUntil(20000) { model.player?.seekable == true }
        ui.onNodeWithContentDescription("Pause").performClick()
        ui.waitUntil(5000) { model.player?.paused == true }
        ui.runOnIdle { model.player!!.jump(20000) }
        ui.onNodeWithContentDescription("Title options").performClick()
        ui.onNodeWithText("Start from beginning").performClick()
        ui.runOnIdle {
            check(model.player!!.position == 0L)
            check(!model.player!!.paused)
            model.closePlayer()
        }
    }

    @Test fun televisionDetailsSheet() {
        val model = library(true)
        val title = model.state.value.titles[0]
        val action = if (title.position > 0) "Resume" else "Play"
        ui.onNodeWithText("Tidal Light").performSemanticsAction(SemanticsActions.OnLongClick)
        ui.onNode(hasText(action) and hasAnyAncestor(isDialog())).assertIsFocused()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        ui.waitUntil(5000) { ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithText("Tidal Light").assertIsFocused()
    }

    @Test fun televisionFocusAndRemote() {
        val model = library(true)
        ui.onNodeWithContentDescription("Cast").assertDoesNotExist()
        ui.onNodeWithText("Tidal Light").assertIsFocused()
        ui.onNodeWithText("Tidal Light").performKeyInput { pressKey(Key.DirectionRight) }
        ui.onNodeWithText("Amber Valley").assertIsFocused()
        ui.onNodeWithText("Amber Valley").performKeyInput { pressKey(Key.DirectionLeft) }
        ui.onNodeWithText("Tidal Light").assertIsFocused()
        ui.onNodeWithText("Tidal Light").performKeyInput { pressKey(Key.DirectionCenter) }
        ui.waitUntil(20000) { model.player?.seekable == true }
        ui.onNodeWithContentDescription("Pause").assertIsFocused()
        ui.runOnIdle { model.player!!.visible = false }
        ui.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        ui.runOnIdle { check(model.player!!.position >= 30000L) }
        ui
            .onNodeWithContentDescription("Pause")
            .assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionCenter) }
        ui.waitUntil(5000) { model.player?.paused == true }
        ui.runOnIdle {
            model.player!!.jump(0)
            model.closePlayer()
        }
        ui.waitUntil(10000) { ui.onAllNodesWithText("Tidal Light").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Tidal Light").assertIsFocused()
    }
}
