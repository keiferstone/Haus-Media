package haus.media.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.model.ProgressConflict
import haus.media.model.formatDurationClock
import haus.media.ui.component.Action
import haus.media.ui.component.CastSheet
import haus.media.ui.component.DetailsSheet
import haus.media.ui.component.Label
import haus.media.ui.component.Page
import haus.media.ui.screen.ConnectScreen
import haus.media.ui.screen.LibraryScreen
import haus.media.ui.screen.MetadataSettingsScreen
import haus.media.ui.screen.PlayerScreen
import haus.media.ui.screen.SettingsScreen
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.Muted
import haus.media.ui.theme.Navy
import haus.media.ui.theme.Panel
import haus.media.ui.theme.Slate
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

internal object Routes {
    const val CONNECT = "connect"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val PRIVACY = "privacy"
    const val METADATA = "metadata"
}

@Composable
internal fun HausApp(viewModel: HausAndroidViewModel) {
    val isTv = LocalIsTv.current
    val snackbarHostState = remember { SnackbarHostState() }
    var tvToastMessage by remember { mutableStateOf("") }
    LaunchedEffect(viewModel) {
        viewModel.userMessages.collect { message ->
            if (isTv) {
                tvToastMessage = message
                delay(3500.milliseconds)
                tvToastMessage = ""
            } else {
                snackbarHostState.showSnackbar(message)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Navy).windowInsetsPadding(WindowInsets.safeDrawing)) {
        key(viewModel.libraryEndpoint) {
            val activePlayback = viewModel.activePlayback
            val libraryGridState = rememberLazyGridState()
            val navController = rememberNavController()
            val navigateBack: () -> Unit = { navController.popBackStack() }
            val catalogState by viewModel.catalogState.collectAsStateWithLifecycle()
            if (activePlayback != null) {
                BackHandler { viewModel.closePlayer() }
                PlayerScreen(activePlayback)
            } else {
                NavHost(
                    navController,
                    startDestination = if (viewModel.libraryEndpoint.isEmpty()) Routes.CONNECT else Routes.LIBRARY,
                    modifier = if (isTv) Modifier.padding(horizontal = 36.dp, vertical = 20.dp) else Modifier,
                ) {
                    composable(Routes.CONNECT) { ConnectScreen(viewModel, { navController.navigate(Routes.PRIVACY) }, navigateBack) }
                    composable(Routes.LIBRARY) {
                        var selectedDetailsTitleId by rememberSaveable { mutableStateOf<String?>(null) }
                        LibraryScreen(viewModel, catalogState, libraryGridState, { navController.navigate(Routes.SETTINGS) }) { title ->
                            selectedDetailsTitleId = title.id
                        }
                        catalogState.titles.firstOrNull { it.id == selectedDetailsTitleId }?.let { selectedTitle ->
                            DetailsSheet(viewModel, selectedTitle) { selectedDetailsTitleId = null }
                        }
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(viewModel, navigateBack) { route -> navController.navigate(route) }
                    }
                    composable(Routes.PRIVACY) {
                        Page(stringResource(R.string.settings_privacy_policy), navigateBack) {
                            viewModel.privacyPolicyText.trim().split("\n\n").forEach { paragraph ->
                                Label(paragraph, Modifier.then(if (isTv) Modifier.focusable() else Modifier), color = Muted)
                            }
                        }
                    }
                    composable(Routes.METADATA) { MetadataSettingsScreen(viewModel, navigateBack) }
                }
            }
            if (viewModel.isCastPickerVisible && !isTv) CastSheet(viewModel)
            val activeConflict = viewModel.progressConflicts.firstOrNull()
            if (activeConflict != null && activePlayback == null) ConflictDialog(viewModel, activeConflict)
        }
        if (isTv) {
            if (tvToastMessage.isNotEmpty()) {
                Label(
                    tvToastMessage,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .background(Panel, RoundedCornerShape(16.dp))
                        .padding(16.dp),
                )
            }
        } else {
            SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter).padding(12.dp))
        }
    }
}

@Composable
private fun ConflictDialog(
    viewModel: HausAndroidViewModel,
    conflict: ProgressConflict,
) {
    val focusRequester = remember { FocusRequester() }
    val isTv = LocalIsTv.current
    AlertDialog(
        onDismissRequest = viewModel::postponeConflict,
        containerColor = Panel,
        title = { Text(stringResource(R.string.conflict_title)) },
        text = {
            Text(
                stringResource(
                    R.string.conflict_body,
                    conflict.localTitle.name,
                    formatDurationClock(conflict.localTitle.position),
                    formatDurationClock(conflict.serverTitle.position),
                ),
            )
        },
        confirmButton = {
            Action(stringResource(R.string.conflict_keep_device), Modifier.focusRequester(focusRequester), isPrimary = true) {
                viewModel.resolveConflict(keepDeviceProgress = true)
            }
            if (isTv) LaunchedEffect(conflict) { focusRequester.requestFocus() }
        },
        dismissButton = {
            Action(stringResource(R.string.conflict_keep_server), secondaryColor = Slate) {
                viewModel.resolveConflict(keepDeviceProgress = false)
            }
        },
    )
}
