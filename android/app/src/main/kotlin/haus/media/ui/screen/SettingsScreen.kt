package haus.media.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.app.Routes
import haus.media.ui.component.Action
import haus.media.ui.component.Confirm
import haus.media.ui.component.Label
import haus.media.ui.component.Page
import haus.media.ui.component.Section
import haus.media.ui.theme.Muted

@Composable
internal fun SettingsScreen(
    viewModel: HausAndroidViewModel,
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    var isForgetDialogVisible by remember { mutableStateOf(false) }
    Page(stringResource(if (viewModel.isSampleLibrary) R.string.settings_sample_title else R.string.action_settings), onBack) {
        if (viewModel.isSampleLibrary) {
            Label(stringResource(R.string.settings_sample_description), color = Muted)
            Action(stringResource(R.string.library_exit_sample), Modifier.fillMaxWidth()) { viewModel.switchLibrary("") }
        } else {
            Section(stringResource(R.string.settings_section_library))
            Action(stringResource(R.string.settings_library_metadata), Modifier.fillMaxWidth()) { onNavigate(Routes.METADATA) }
            Action(stringResource(R.string.settings_refresh_library), Modifier.fillMaxWidth()) {
                viewModel.refresh()
                onBack()
            }
            Section(stringResource(R.string.settings_section_server))
            Label(viewModel.libraryEndpoint.substringBefore("/device/"), color = Muted)
            Action(stringResource(R.string.settings_server_connection), Modifier.fillMaxWidth()) { onNavigate(Routes.CONNECT) }
            Action(stringResource(R.string.settings_forget_server), Modifier.fillMaxWidth()) { isForgetDialogVisible = true }
        }
        Section(stringResource(R.string.settings_section_about))
        Action(stringResource(R.string.settings_privacy_policy), Modifier.fillMaxWidth()) { onNavigate(Routes.PRIVACY) }
    }
    if (isForgetDialogVisible) {
        Confirm(
            title = stringResource(R.string.settings_forget_title),
            body = stringResource(R.string.settings_forget_body),
            confirmLabel = stringResource(R.string.settings_forget_confirm),
            onCancel = { isForgetDialogVisible = false },
            onConfirm = { viewModel.switchLibrary("") },
        )
    }
}
