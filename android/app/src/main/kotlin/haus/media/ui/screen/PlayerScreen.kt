package haus.media.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import haus.media.R
import haus.media.model.formatDurationClock
import haus.media.platform.PlaybackController
import haus.media.ui.component.CastButton
import haus.media.ui.component.Cover
import haus.media.ui.component.DetailsSheet
import haus.media.ui.component.GlyphButton
import haus.media.ui.component.Label
import haus.media.ui.theme.Ice
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.MobileGap
import haus.media.ui.theme.MobileMargin
import haus.media.ui.theme.Muted
import haus.media.ui.theme.Navy
import haus.media.ui.theme.Panel
import haus.media.ui.theme.Steel
import org.videolan.libvlc.util.VLCVideoLayout

@Composable
internal fun PlayerScreen(playbackController: PlaybackController) {
    val viewModel = playbackController.viewModel
    val isTv = LocalIsTv.current
    var areDetailsVisible by remember(playbackController) { mutableStateOf(false) }
    val hostView = LocalView.current
    val playButtonFocusRequester = remember { FocusRequester() }
    val backButtonFocusRequester = remember { FocusRequester() }
    DisposableEffect(playbackController, playbackController.isPaused, playbackController.isReady) {
        hostView.keepScreenOn = !playbackController.isCasting && !playbackController.isPaused && playbackController.isReady
        onDispose { hostView.keepScreenOn = false }
    }
    val playerContainerFocusRequester = remember { FocusRequester() }
    LaunchedEffect(playbackController.areControlsVisible, playbackController.isReady, viewModel.isCastPickerVisible) {
        if (!viewModel.isCastPickerVisible && (!isTv || (!playbackController.areControlsVisible && playbackController.isReady))) {
            playerContainerFocusRequester.requestFocus()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { keyEvent ->
                !viewModel.isCastPickerVisible && !areDetailsVisible && playbackController.handleKeyEvent(keyEvent.nativeKeyEvent)
            }.focusRequester(playerContainerFocusRequester)
            .focusable(),
    ) {
        if (playbackController.isVideo) {
            AndroidView(
                factory = { context -> VLCVideoLayout(context).apply { isFocusable = false } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { playbackController.detachVideoSurface() },
                update = { videoLayout -> playbackController.openMedia(videoLayout) },
            )
            val toggleControlsLabel = stringResource(R.string.player_toggle_controls)
            Box(
                Modifier
                    .fillMaxSize()
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = null, indication = null, onClickLabel = toggleControlsLabel) {
                        if (playbackController.areControlsVisible && playbackController.isReady && !playbackController.isPaused) {
                            playbackController.areControlsVisible = false
                        } else {
                            playbackController.revealControls()
                        }
                    },
            )
        } else {
            LaunchedEffect(playbackController) { playbackController.openMedia() }
            Cover(
                viewModel = viewModel,
                title = playbackController.title,
                modifier = Modifier.align(Alignment.Center).fillMaxWidth(.72f).fillMaxHeight(.52f),
            )
        }
        if (!playbackController.isReady) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .background(Navy.copy(alpha = .9f), CircleShape)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = Steel)
                Label(stringResource(R.string.player_opening), color = Steel, fontSizeSp = 14)
            }
        }
        if (playbackController.areControlsVisible || !playbackController.isReady) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Navy.copy(alpha = .78f))
                    .padding(horizontal = if (isTv) 36.dp else 4.dp, vertical = if (isTv) 18.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlyphButton(
                    R.drawable.ic_arrow_back,
                    stringResource(R.string.player_back_to_library),
                    modifier = Modifier.focusRequester(backButtonFocusRequester),
                ) {
                    viewModel.closePlayer()
                }
                Label(
                    playbackController.title.name,
                    Modifier.weight(1f).padding(horizontal = 12.dp),
                    fontSizeSp = 19,
                    isBold = true,
                    maxLines = 2,
                )
                if (!isTv) CastButton(viewModel)
                GlyphButton(R.drawable.ic_more, stringResource(R.string.player_title_options)) {
                    playbackController.revealControls()
                    areDetailsVisible = true
                }
            }
        }
        if (playbackController.areControlsVisible && playbackController.isReady) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Navy.copy(alpha = .9f))
                    .padding(horizontal = if (isTv) 36.dp else MobileMargin, vertical = if (isTv) 22.dp else MobileGap),
            ) {
                if (playbackController.isCasting) {
                    Label(
                        viewModel.castOutputManager.selectedRenderer
                            ?.displayName
                            .orEmpty(),
                        color = Steel,
                    )
                    Label(stringResource(R.string.cast_hint), color = Muted, fontSizeSp = 13)
                }
                val displayedPositionMillis = playbackController.draggingPositionMillis ?: playbackController.positionMillis
                val formattedDuration =
                    if (playbackController.durationMillis > 0) {
                        formatDurationClock(playbackController.durationMillis)
                    } else {
                        stringResource(R.string.player_live)
                    }
                Label("${formatDurationClock(displayedPositionMillis)}  /  $formattedDuration", color = Steel, fontSizeSp = 14)
                val progressFraction =
                    (displayedPositionMillis.toFloat() / playbackController.durationMillis.coerceAtLeast(1)).coerceIn(0f, 1f)
                val positionDescription = stringResource(R.string.player_position_description)
                if (isTv) {
                    TvTimeline(playbackController, progressFraction, positionDescription)
                } else {
                    Slider(
                        value = progressFraction,
                        enabled = playbackController.isSeekable,
                        modifier = Modifier.semantics { contentDescription = positionDescription },
                        onValueChange = { fraction ->
                            playbackController.draggingPositionMillis = (fraction * playbackController.durationMillis).toLong()
                            playbackController.revealControls()
                        },
                        onValueChangeFinished = {
                            playbackController.draggingPositionMillis?.let(playbackController::seekTo)
                            playbackController.draggingPositionMillis = null
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (isTv) 22.dp else 16.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphButton(R.drawable.ic_replay_10, stringResource(R.string.player_rewind_10)) {
                        playbackController.seekTo(playbackController.positionMillis - 10000)
                    }
                    GlyphButton(
                        iconResId = if (playbackController.isPaused) R.drawable.ic_play_arrow else R.drawable.ic_pause,
                        contentDescription =
                            stringResource(
                                if (playbackController.isPaused) R.string.action_play else R.string.action_pause,
                            ),
                        modifier = Modifier.focusRequester(playButtonFocusRequester),
                        isPrimary = true,
                        onClick = playbackController::togglePlayPause,
                    )
                    GlyphButton(R.drawable.ic_forward_30, stringResource(R.string.player_forward_30)) {
                        playbackController.seekTo(playbackController.positionMillis + 30000)
                    }
                }
            }
        }
        if (isTv && (playbackController.areControlsVisible || !playbackController.isReady)) {
            LaunchedEffect(playbackController, playbackController.isReady) {
                if (!areDetailsVisible && !viewModel.isCastPickerVisible) {
                    if (playbackController.isReady) playButtonFocusRequester.requestFocus() else backButtonFocusRequester.requestFocus()
                }
            }
        }
        if (areDetailsVisible) {
            DetailsSheet(viewModel, playbackController.title, playbackController) {
                areDetailsVisible = false
                playbackController.revealControls()
            }
        }
    }
}

@Composable
private fun TvTimeline(
    playbackController: PlaybackController,
    progressFraction: Float,
    contentDescriptionText: String,
) {
    var isFocused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .semantics {
                contentDescription = contentDescriptionText
                progressBarRangeInfo = ProgressBarRangeInfo(progressFraction, 0f..1f)
            }.onFocusChanged { isFocused = it.isFocused }
            .onPreviewKeyEvent { keyEvent ->
                val seekDeltaMillis =
                    when (keyEvent.key) {
                        Key.DirectionLeft -> -10000L
                        Key.DirectionRight -> 10000L
                        else -> return@onPreviewKeyEvent false
                    }
                if (keyEvent.type == KeyEventType.KeyDown) {
                    playbackController.seekTo(playbackController.positionMillis + seekDeltaMillis)
                }
                true
            }.focusable(playbackController.isSeekable),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (isFocused) 10.dp else 5.dp)
                .clip(CircleShape)
                .background(if (isFocused) Muted else Panel),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progressFraction).background(if (isFocused) Ice else Steel))
        }
    }
}
