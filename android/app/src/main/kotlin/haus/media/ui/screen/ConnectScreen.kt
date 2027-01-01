package haus.media.ui.screen

import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.model.DOWNLOADS_ENDPOINT
import haus.media.model.SAMPLE_ENDPOINT
import haus.media.platform.DiscoveryState
import haus.media.platform.discoverNearbyServers
import haus.media.ui.component.Action
import haus.media.ui.component.Brand
import haus.media.ui.component.Label
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.MobileGap
import haus.media.ui.theme.MobileMargin
import haus.media.ui.theme.Muted
import haus.media.ui.theme.Steel

@Composable
internal fun ConnectScreen(
    viewModel: HausAndroidViewModel,
    onOpenPrivacy: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val isTv = LocalIsTv.current
    var selectedServerAddress by rememberSaveable { mutableStateOf("") }
    var searchAttempt by remember { mutableIntStateOf(0) }
    BackHandler(selectedServerAddress.isNotEmpty()) { selectedServerAddress = "" }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 540.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isTv) 26.dp else MobileMargin, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 14.dp else MobileGap),
        ) {
            Brand()
            if (selectedServerAddress.isEmpty()) {
                val discoveryFlow = remember(searchAttempt) { discoverNearbyServers(context.applicationContext) }
                val discoveryState by discoveryFlow.collectAsStateWithLifecycle(
                    initialValue = DiscoveryState(),
                    minActiveState = Lifecycle.State.RESUMED,
                )
                Label(stringResource(R.string.connect_heading), fontSizeSp = 28, isBold = true)
                Label(stringResource(R.string.connect_hint), color = Muted)
                Label(stringResource(discoveryState.statusStringResId), color = Steel, fontSizeSp = 15)
                discoveryState.servers.forEach { server ->
                    Action("${server.label}  ·  ${server.address}", Modifier.fillMaxWidth(), isPrimary = true) {
                        if (viewModel.libraryEndpoint.startsWith("http://${server.address}/device/")) {
                            onBack()
                        } else {
                            selectedServerAddress = server.address
                        }
                    }
                }
                Action(stringResource(R.string.connect_search_again), Modifier.fillMaxWidth()) { searchAttempt++ }
                if (viewModel.libraryEndpoint.isEmpty()) {
                    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
                    if (downloadStates.values.any { it.isDone }) {
                        Action(stringResource(R.string.connect_downloaded_media), Modifier.fillMaxWidth()) {
                            viewModel.switchLibrary(DOWNLOADS_ENDPOINT)
                        }
                    }
                    Action(stringResource(R.string.connect_sample_library), Modifier.fillMaxWidth()) {
                        viewModel.switchLibrary(SAMPLE_ENDPOINT)
                    }
                } else {
                    Action(stringResource(R.string.action_cancel), Modifier.fillMaxWidth(), onClick = onBack)
                }
                Action(stringResource(R.string.settings_privacy_policy), Modifier.fillMaxWidth(), onClick = onOpenPrivacy)
            } else {
                var connectionState by remember(selectedServerAddress) { mutableStateOf("connecting") }
                val dashboardUrl = "http://$selectedServerAddress/"
                LaunchedEffect(selectedServerAddress) {
                    viewModel.requestAccess(selectedServerAddress, isTv) { nextState -> connectionState = nextState }
                }
                val (headingText, bodyText) =
                    when (connectionState) {
                        "pending" ->
                            stringResource(R.string.approval_title) to
                                stringResource(R.string.approval_message, Build.MODEL, dashboardUrl)
                        "setup" ->
                            stringResource(R.string.setup_title) to
                                stringResource(R.string.setup_message, dashboardUrl)
                        "denied" ->
                            stringResource(R.string.denied_title) to
                                stringResource(R.string.denied_message)
                        "expired" ->
                            stringResource(R.string.expired_title) to
                                stringResource(R.string.expired_message)
                        "error" ->
                            stringResource(R.string.connection_failed) to
                                stringResource(R.string.connection_help)
                        else ->
                            stringResource(R.string.connect_connecting_title) to
                                stringResource(R.string.connect_connecting_message)
                    }
                Label(headingText, fontSizeSp = 26, isBold = true)
                Label(selectedServerAddress, color = Steel)
                Label(bodyText, color = Muted)
                if (!isTv && (connectionState == "pending" || connectionState == "setup")) {
                    val fallbackMessage = stringResource(R.string.connect_open_dashboard_fallback, dashboardUrl)
                    Action(stringResource(R.string.connect_open_dashboard), Modifier.fillMaxWidth(), isPrimary = true) {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    dashboardUrl.toUri(),
                                ),
                            )
                        }.onFailure { viewModel.notifyUser(fallbackMessage) }
                    }
                }
                Action(stringResource(R.string.connect_back_to_servers), Modifier.fillMaxWidth()) { selectedServerAddress = "" }
            }
        }
    }
}
