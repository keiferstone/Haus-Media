package haus.media.ui.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.ui.theme.Ice
import haus.media.ui.theme.MobileGap
import haus.media.ui.theme.Muted
import haus.media.ui.theme.Panel
import haus.media.ui.theme.SheetProperties
import haus.media.ui.theme.Steel
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun CastSheet(viewModel: HausAndroidViewModel) {
    val castOutputManager = viewModel.castOutputManager
    var hasTimedOut by remember { mutableStateOf(false) }
    DisposableEffect(castOutputManager) {
        castOutputManager.startDiscovery()
        onDispose { castOutputManager.stopDiscovery() }
    }
    LaunchedEffect(castOutputManager) {
        delay(10000.milliseconds)
        hasTimedOut = true
    }
    ModalBottomSheet(
        onDismissRequest = { viewModel.isCastPickerVisible = false },
        containerColor = Panel,
        properties = SheetProperties,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.cast_to), style = MaterialTheme.typography.headlineSmall)
            castOutputManager.selectedRenderer?.let { rendererItem ->
                Label(stringResource(R.string.cast_selected, rendererItem.displayName), color = Ice)
                Action(stringResource(R.string.cast_play_on_phone), isPrimary = true) { viewModel.chooseOutputRenderer(null) }
            }
            val statusMessage =
                when {
                    castOutputManager.hasDiscoveryFailed -> stringResource(R.string.cast_discovery_unavailable)
                    castOutputManager.discoveredDevices.isNotEmpty() -> stringResource(R.string.cast_choose_device)
                    hasTimedOut -> stringResource(R.string.cast_none_found)
                    else -> stringResource(R.string.cast_searching)
                }
            Label(statusMessage, color = Muted)
            castOutputManager.discoveredDevices.forEach { rendererItem ->
                TextButton({ viewModel.chooseOutputRenderer(rendererItem) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Symbol(R.drawable.ic_cast, null, Steel)
                    Spacer(Modifier.width(MobileGap))
                    Text(rendererItem.displayName, Modifier.weight(1f))
                }
            }
            TextButton({ viewModel.isCastPickerVisible = false }, Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    }
}
