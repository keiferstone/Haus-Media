package haus.media.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.ui.component.Action
import haus.media.ui.component.Label
import haus.media.ui.component.Note
import haus.media.ui.component.Page
import haus.media.ui.component.Section
import haus.media.ui.theme.Cloud
import haus.media.ui.theme.Ice
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.Panel
import haus.media.ui.theme.Slate
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
internal fun MetadataSettingsScreen(
    viewModel: HausAndroidViewModel,
    onBack: () -> Unit,
) {
    val libraryEndpoint = viewModel.libraryEndpoint
    var settingsJson by remember { mutableStateOf<JSONObject?>(null) }
    var hasLoadFailed by remember { mutableStateOf(false) }
    LaunchedEffect(libraryEndpoint) {
        try {
            settingsJson = viewModel.libraryRepository.fetchMetadataSettings(libraryEndpoint)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            hasLoadFailed = true
        }
    }
    Page(stringResource(R.string.settings_library_metadata), onBack) {
        val loadedSettings = settingsJson
        if (loadedSettings == null) {
            Note(stringResource(if (hasLoadFailed) R.string.metadata_unavailable else R.string.metadata_loading))
            return@Page
        }
        val optionStates =
            remember(loadedSettings) {
                mutableStateMapOf<String, Boolean>().apply {
                    for (fieldName in listOf("Embedded", "LocalArt", "Frames")) {
                        put(fieldName, loadedSettings.optBoolean(fieldName))
                    }
                }
            }
        val savedMessage = stringResource(R.string.metadata_saved)

        fun saveSettings(refresh: Boolean = false) {
            val requestBody = JSONObject().put("Revision", loadedSettings.getLong("Revision"))
            optionStates.forEach { (fieldName, isChecked) -> requestBody.put(fieldName, isChecked) }
            requestBody.put("Refresh", refresh)
            viewModel.updateMetadataSettings(requestBody, savedMessage, onBack)
        }
        Note(stringResource(R.string.metadata_intro))
        val processed = loadedSettings.optInt("Processed")
        Note(
            pluralStringResource(
                if (loadedSettings.optBoolean("Busy")) R.plurals.metadata_status_busy else R.plurals.metadata_status_idle,
                processed,
                processed,
            ),
        )
        if (!loadedSettings.optBoolean("FFmpeg") || !loadedSettings.optBoolean("Probe")) {
            Note(stringResource(R.string.metadata_ffmpeg_note))
        }
        Section(stringResource(R.string.metadata_section_local))
        OptionRow(stringResource(R.string.metadata_option_embedded), optionStates.getValue("Embedded")) {
            optionStates["Embedded"] = it
        }
        OptionRow(stringResource(R.string.metadata_option_local_art), optionStates.getValue("LocalArt")) {
            optionStates["LocalArt"] = it
        }
        OptionRow(stringResource(R.string.metadata_option_frames), optionStates.getValue("Frames")) {
            optionStates["Frames"] = it
        }
        Action(stringResource(R.string.action_save), Modifier.fillMaxWidth(), isPrimary = true) { saveSettings() }
        Action(stringResource(R.string.metadata_refresh), Modifier.fillMaxWidth()) { saveSettings(refresh = true) }
    }
}

@Composable
private fun OptionRow(
    label: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val isTv = LocalIsTv.current
    var isFocused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isFocused) Slate else Panel)
            .border(2.dp, if (isFocused) Ice else Color.Transparent, RoundedCornerShape(14.dp))
            .onFocusChanged { isFocused = it.isFocused }
            .toggleable(value = isChecked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(label, Modifier.weight(1f).padding(end = 12.dp), Cloud)
        if (isTv) {
            androidx.tv.material3.Switch(isChecked, null)
        } else {
            Switch(isChecked, null)
        }
    }
}
