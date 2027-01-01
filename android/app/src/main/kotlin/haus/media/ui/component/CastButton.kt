package haus.media.ui.component

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.ui.theme.Cloud
import haus.media.ui.theme.Ice
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun CastButton(viewModel: HausAndroidViewModel) {
    val selectedRenderer = viewModel.castOutputManager.selectedRenderer
    val isConnecting = selectedRenderer != null && viewModel.activePlayback?.isReady == false
    var animationFrame by remember { mutableIntStateOf(0) }
    LaunchedEffect(isConnecting) {
        while (isConnecting) {
            delay(300.milliseconds)
            animationFrame = (animationFrame + 1) % 3
        }
    }
    val iconResId =
        when {
            isConnecting -> listOf(R.drawable.ic_cast_one, R.drawable.ic_cast_two, R.drawable.ic_cast)[animationFrame]
            selectedRenderer == null -> R.drawable.ic_cast
            else -> R.drawable.ic_cast_connected
        }
    GlyphButton(
        iconResId = iconResId,
        contentDescription =
            selectedRenderer?.let { stringResource(R.string.cast_to_device, it.displayName) }
                ?: stringResource(R.string.cast_label),
        color = if (selectedRenderer == null) Cloud else Ice,
    ) { viewModel.isCastPickerVisible = true }
}
