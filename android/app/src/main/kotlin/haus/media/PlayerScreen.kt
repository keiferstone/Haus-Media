package haus.media

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.videolan.libvlc.util.VLCVideoLayout

@Composable
internal fun CastButton(model: HausModel) {
    val receiver = model.cast.selected
    val loading = receiver != null && model.player?.ready == false
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(loading) {
        while (loading) {
            delay(300)
            frame = (frame + 1) % 3
        }
    }
    val icon =
        when {
            loading -> listOf(R.drawable.ic_cast_one, R.drawable.ic_cast_two, R.drawable.ic_cast)[frame]
            receiver == null -> R.drawable.ic_cast
            else -> R.drawable.ic_cast_connected
        }
    GlyphButton(
        icon,
        receiver?.let { "Cast to " + it.displayName } ?: "Cast",
        color = if (receiver == null) Cloud else Ice,
    ) { model.picker = true }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun CastSheet(model: HausModel) {
    val cast = model.cast
    var timeout by remember { mutableStateOf(false) }
    DisposableEffect(cast) {
        cast.start()
        onDispose { cast.stop() }
    }
    LaunchedEffect(cast) {
        delay(10000)
        timeout = true
    }
    ModalBottomSheet(onDismissRequest = { model.picker = false }, containerColor = Panel, properties = SheetProperties) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Cast to", style = MaterialTheme.typography.headlineSmall)
            cast.selected?.let {
                Label("Selected · " + it.displayName, color = Ice)
                Action("Play on this phone", primary = true) { model.chooseOutput(null) }
            }
            val message =
                when {
                    cast.failed -> "Discovery unavailable. Check local network access."
                    cast.devices.isNotEmpty() -> "Choose where to play"
                    timeout -> "No devices found yet. Check that both devices are on the same Wi-Fi."
                    else -> "Searching for Google Cast devices…"
                }
            Label(message, color = Muted)
            cast.devices.forEach { item ->
                TextButton({ model.chooseOutput(item) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Symbol(R.drawable.ic_cast, null, Steel)
                    Spacer(Modifier.width(MobileGap))
                    Text(item.displayName, Modifier.weight(1f))
                }
            }
            TextButton({ model.picker = false }, Modifier.align(Alignment.End)) { Text("Cancel") }
        }
    }
}

@Composable
internal fun PlayerScreen(p: Playback) {
    val model = p.model
    val tv = IsTV.current
    var details by remember(p) { mutableStateOf(false) }
    val view = LocalView.current
    val playFocus = remember { FocusRequester() }
    DisposableEffect(p, p.paused, p.ready) {
        view.keepScreenOn = !p.casting && !p.paused && p.ready
        onDispose { view.keepScreenOn = false }
    }
    val playerFocus = remember { FocusRequester() }
    LaunchedEffect(p.visible, model.picker) {
        if (!model.picker && (!tv || !p.visible)) playerFocus.requestFocus()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { !model.picker && !details && p.key(it.nativeKeyEvent) }
            .focusRequester(playerFocus)
            .focusable(),
    ) {
        if (p.video) {
            AndroidView(
                factory = { context -> VLCVideoLayout(context).apply { isFocusable = false } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { p.detach() },
                update = { layout -> p.open(layout) },
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = null, indication = null, onClickLabel = "Show or hide controls") {
                        if (p.visible && p.ready && !p.paused) p.visible = false else p.reveal()
                    },
            )
        } else {
            LaunchedEffect(p) { p.open() }
            Cover(model, p.title, Modifier.align(Alignment.Center).fillMaxWidth(.72f).fillMaxHeight(.52f))
        }
        if (p.visible) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Navy.copy(alpha = .78f))
                    .padding(horizontal = if (tv) 36.dp else 4.dp, vertical = if (tv) 18.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlyphButton(R.drawable.ic_arrow_back, "Back to library") { model.closePlayer() }
                Label(p.title.name, Modifier.weight(1f).padding(horizontal = 12.dp), size = 19, bold = true, lines = 2)
                if (!tv) CastButton(model)
                GlyphButton(R.drawable.ic_more, "Title options") {
                    p.reveal()
                    details = true
                }
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Navy.copy(alpha = .9f))
                    .padding(horizontal = if (tv) 36.dp else MobileMargin, vertical = if (tv) 22.dp else MobileGap),
            ) {
                if (p.casting) {
                    Label(
                        model.cast.selected
                            ?.displayName
                            .orEmpty(),
                        color = Steel,
                    )
                    Label("Stay on Wi-Fi. Back stops casting.", color = Muted, size = 13)
                }
                val time = p.dragging ?: p.position
                val total = if (p.duration > 0) clock(p.duration) else "Live"
                Label(if (p.ready) "${clock(time)}  /  $total" else "Opening…", color = Steel, size = 14)
                val fraction = (time.toFloat() / p.duration.coerceAtLeast(1)).coerceIn(0f, 1f)
                if (tv) {
                    TvTimeline(p, fraction)
                } else {
                    Slider(
                        value = fraction,
                        enabled = p.seekable,
                        modifier = Modifier.semantics { contentDescription = "Playback position" },
                        onValueChange = {
                            p.dragging = (it * p.duration).toLong()
                            p.reveal()
                        },
                        onValueChangeFinished = {
                            p.dragging?.let(p::jump)
                            p.dragging = null
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (tv) 22.dp else 16.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphButton(R.drawable.ic_replay_10, "Rewind 10 seconds") { p.jump(p.position - 10000) }
                    GlyphButton(
                        if (p.paused) R.drawable.ic_play_arrow else R.drawable.ic_pause,
                        if (p.paused) "Play" else "Pause",
                        Modifier.focusRequester(playFocus),
                        primary = true,
                        onClick = p::toggle,
                    )
                    GlyphButton(R.drawable.ic_forward_30, "Forward 30 seconds") { p.jump(p.position + 30000) }
                }
            }
            if (tv) LaunchedEffect(p) { playFocus.requestFocus() }
        }
        if (details) {
            DetailsSheet(model, p.title, p) {
                details = false
                p.reveal()
            }
        }
    }
}

@Composable
private fun TvTimeline(
    p: Playback,
    fraction: Float,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .semantics {
                contentDescription = "Playback position"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            }.onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { key ->
                val delta =
                    when (key.key) {
                        Key.DirectionLeft -> -10000L
                        Key.DirectionRight -> 10000L
                        else -> return@onPreviewKeyEvent false
                    }
                if (key.type == KeyEventType.KeyDown) p.jump(p.position + delta)
                true
            }.focusable(p.seekable),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (focused) 10.dp else 5.dp)
                .clip(CircleShape)
                .background(if (focused) Muted else Panel),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(if (focused) Ice else Steel))
        }
    }
}
