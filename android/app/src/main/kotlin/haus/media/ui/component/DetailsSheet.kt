package haus.media.ui.component

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.model.Title
import haus.media.model.formatDurationClock
import haus.media.model.joinMetadataFields
import haus.media.platform.PlaybackController
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.Panel
import haus.media.ui.theme.SheetProperties
import haus.media.ui.theme.Slate
import org.json.JSONObject
import java.util.Locale

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun DetailsSheet(
    viewModel: HausAndroidViewModel,
    title: Title,
    playbackController: PlaybackController? = null,
    onDismiss: () -> Unit,
) {
    val isTv = LocalIsTv.current
    val playButtonFocusRequester = remember { FocusRequester() }
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val catalogState by viewModel.catalogState.collectAsStateWithLifecycle()
    val isOnline = viewModel.isServerLibrary && !catalogState.isOffline
    var isMatchingMetadata by rememberSaveable { mutableStateOf(false) }
    var lookupQuery by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = isTv),
        containerColor = Panel,
        properties = SheetProperties,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isTv) 36.dp else 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Label(title.name, fontSizeSp = 22, isBold = true)
            val durationMillis = playbackController?.durationMillis?.takeIf { it > 0 } ?: title.duration
            // Older servers don't report sizes, but a download has one on disk.
            val fileSizeBytes =
                title.size.takeIf { it > 0 } ?: viewModel.libraryRepository.downloadStore
                    .mediaFile(title)
                    .length()
            Column {
                Note(joinMetadataFields(title.artist, title.album, title.year, title.genre))
                if (title.track.isNotEmpty()) Note(stringResource(R.string.details_track, title.track))
                Note(
                    joinMetadataFields(
                        title.format.uppercase(Locale.ROOT),
                        if (durationMillis > 0) formatDurationClock(durationMillis) else "",
                        if (fileSizeBytes > 0) Formatter.formatShortFileSize(LocalContext.current, fileSizeBytes) else "",
                    ),
                )
                Note(joinMetadataFields(title.folder, if (title.fileTitle.isEmpty()) "" else "${title.fileTitle}.${title.format}"))
                if (title.source.isNotEmpty()) Note(stringResource(R.string.details_matched_by, title.source))
            }
            Action(
                label =
                    stringResource(
                        if (playbackController != null && !playbackController.isPaused) {
                            R.string.action_continue
                        } else if (playbackController != null || title.position > 0) {
                            R.string.action_resume
                        } else {
                            R.string.action_play
                        },
                    ),
                modifier = Modifier.fillMaxWidth().focusRequester(playButtonFocusRequester),
                isPrimary = true,
                isEnabled = playbackController == null || playbackController.isReady,
            ) {
                onDismiss()
                if (playbackController == null) {
                    viewModel.refresh(title.id)
                } else if (playbackController.isPaused) {
                    playbackController.togglePlayPause()
                }
            }
            if ((playbackController?.positionMillis ?: title.position) > 0) {
                Action(
                    label = stringResource(R.string.details_start_over),
                    modifier = Modifier.fillMaxWidth(),
                    isEnabled = playbackController == null || playbackController.isSeekable,
                    secondaryColor = Slate,
                ) {
                    onDismiss()
                    if (playbackController == null) {
                        viewModel.refresh(title.id, shouldRestart = true)
                    } else {
                        playbackController.seekTo(0)
                        if (playbackController.isPaused) playbackController.togglePlayPause()
                    }
                }
            }
            val download = downloadStates[title.id]
            val context = LocalContext.current
            val notificationPermissionLauncher =
                rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.startDownload(title.id) }
            // The download runs either way; permission only makes its progress notification visible.
            val startDownloadWithPermission = {
                if (!isTv &&
                    Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.startDownload(title.id)
                }
            }
            if (download == null) {
                if (isOnline) {
                    Action(
                        label = stringResource(R.string.download_action),
                        modifier = Modifier.fillMaxWidth(),
                        secondaryColor = Slate,
                        onClick = startDownloadWithPermission,
                    )
                }
            } else {
                if (download.hasFailed) {
                    Note(stringResource(R.string.download_failed))
                    if (isOnline) {
                        Action(
                            label = stringResource(R.string.download_retry),
                            modifier = Modifier.fillMaxWidth(),
                            secondaryColor = Slate,
                            onClick = startDownloadWithPermission,
                        )
                    }
                } else if (!download.isDone) {
                    Note(stringResource(R.string.download_progress, download.progressPercent))
                }
                Action(
                    label =
                        stringResource(
                            if (download.isDone || download.hasFailed) R.string.download_remove else R.string.download_cancel,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                    secondaryColor = Slate,
                ) { viewModel.removeDownload(title.id) }
            }
            if (title.overview.isNotEmpty()) {
                Label(title.overview, Modifier.then(if (LocalIsTv.current) Modifier.focusable() else Modifier))
            }
            if (isOnline && !isMatchingMetadata) {
                Action(
                    label = stringResource(R.string.details_match_metadata),
                    modifier = Modifier.fillMaxWidth(),
                    secondaryColor = Slate,
                ) { isMatchingMetadata = true }
            }
            if (isMatchingMetadata) {
                val lookupQueuedMessage = stringResource(R.string.details_lookup_queued)
                val localOnlyQueuedMessage = stringResource(R.string.details_local_only_queued)
                Section(stringResource(R.string.details_match_metadata))
                Note(stringResource(R.string.details_match_note))
                Input(
                    value = lookupQuery,
                    hint = stringResource(if (title.isMusic) R.string.details_match_hint_music else R.string.details_match_hint_video),
                ) { lookupQuery = it }
                Action(stringResource(R.string.details_look_up), Modifier.fillMaxWidth(), isPrimary = true) {
                    viewModel.updateServerRoute(
                        route = "lookup/" + title.id,
                        requestBody = JSONObject().put("Query", lookupQuery.trim()),
                        successMessage = lookupQueuedMessage,
                        onComplete = onDismiss,
                    )
                }
                Note(stringResource(R.string.details_local_only_note))
                Action(stringResource(R.string.details_local_only), Modifier.fillMaxWidth(), secondaryColor = Slate) {
                    viewModel.updateServerRoute(
                        route = "lookup/" + title.id,
                        requestBody = JSONObject().put("LocalOnly", true),
                        successMessage = localOnlyQueuedMessage,
                        onComplete = onDismiss,
                    )
                }
            }
        }
        if (isTv && (playbackController == null || playbackController.isReady)) {
            LaunchedEffect(title.id, playbackController?.isReady) { playButtonFocusRequester.requestFocus() }
        }
    }
}
