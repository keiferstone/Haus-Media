package haus.media

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import haus.media.app.MainComponentActivity
import haus.media.model.SAMPLE_ENDPOINT
import org.junit.Rule
import org.junit.Test

class EdgeToEdgeTest {
    @get:Rule val composeRule = createAndroidComposeRule<MainComponentActivity>()

    // Use the production window so the test exercises enableEdgeToEdge and real system insets.
    @Test fun playerControlsStayInsideSystemBars() {
        val viewModel =
            composeRule.runOnIdle {
                ViewModelProvider(composeRule.activity)[HausAndroidViewModel::class.java].apply {
                    switchLibrary(SAMPLE_ENDPOINT)
                }
            }
        composeRule.waitUntil(15000) {
            viewModel.catalogState.value.titles
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Tidal Light").performClick()
        composeRule.waitUntil(20000) { viewModel.activePlayback?.isSeekable == true }
        composeRule.runOnIdle { viewModel.activePlayback!!.revealControls() }
        for (label in listOf("Back to library", "Rewind 10 seconds", "Forward 30 seconds")) {
            val bounds =
                composeRule
                    .onNodeWithContentDescription(label)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInWindow
            composeRule.runOnIdle {
                val decor = composeRule.activity.window.decorView
                val types = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                val insets = checkNotNull(ViewCompat.getRootWindowInsets(decor)).getInsets(types)
                check(
                    bounds.left >= insets.left &&
                        bounds.top >= insets.top &&
                        bounds.right <= decor.width - insets.right &&
                        bounds.bottom <= decor.height - insets.bottom,
                ) { "$label at $bounds overlaps window insets $insets" }
            }
        }
        composeRule.runOnIdle { viewModel.closePlayer() }
    }
}
