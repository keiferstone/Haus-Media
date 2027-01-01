package haus.media

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.tv.material3.CardDefaults as TvCardDefaults

@Composable
internal fun LibraryScreen(
    model: HausModel,
    state: Catalog,
    grid: LazyGridState,
    settings: () -> Unit,
    details: (Title) -> Unit,
) {
    val tv = IsTV.current
    val downloads by model.downloads.collectAsStateWithLifecycle()
    val saved = downloads.keys
    val titles =
        remember(state.titles, model.filter, model.query, saved) {
            state.titles.matching(model.filter, model.query, saved)
        }
    val filters =
        if (saved.isEmpty() || model.base == DOWNLOADS) {
            state.filters
        } else {
            state.filters.take(2) + "Downloaded" + state.filters.drop(2)
        }
    LaunchedEffect(saved.isEmpty()) {
        if (saved.isEmpty() && model.filter == "Downloaded") model.filter = "All"
    }
    val scope = rememberCoroutineScope()
    val initial = remember { FocusRequester() }
    var restoreFocus by remember { mutableStateOf(tv) }
    val reset: () -> Unit = { scope.launch { grid.scrollToItem(0) } }
    Column(Modifier.fillMaxSize()) {
        if (tv) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Label("H A U S", Modifier.weight(1f), Steel, 23, true, 1)
                if (model.sample) Action("Exit sample") { model.switchLibrary("") }
                if (model.base == DOWNLOADS) Action("Exit downloads") { model.switchLibrary("") }
                Action("Refresh") { model.refresh() }
                if (model.base != DOWNLOADS) Action("Settings", onClick = settings)
            }
        } else {
            MobileBar(
                title = { Label("H A U S", color = Steel, size = 23, bold = true, lines = 1) },
                actions = {
                    if (model.sample) TextButton({ model.switchLibrary("") }) { Text("Exit sample") }
                    if (model.base == DOWNLOADS) {
                        TextButton({ model.switchLibrary("") }) { Text("Exit downloads") }
                    } else {
                        GlyphButton(R.drawable.ic_settings, "Settings", onClick = settings)
                    }
                    CastButton(model)
                },
            )
        }
        val margin = if (tv) 6.dp else MobileMargin
        Box(Modifier.padding(horizontal = margin)) {
            Input(model.query, "Search titles, artists, albums…", search = true) {
                model.query = it
                reset()
            }
        }
        FilterStrip(filters, model.filter) {
            model.filter = it
            reset()
        }
        Column(Modifier.fillMaxSize().padding(horizontal = margin)) {
            val status =
                when {
                    state.loading -> "Updating library…"
                    state.error != null -> state.error
                    state.titles.isEmpty() && model.base == DOWNLOADS -> "No downloads"
                    state.titles.isEmpty() -> "Library empty. Check your media folders."
                    titles.isEmpty() -> "No matching titles"
                    titles.size == 1 -> "1 title"
                    else -> "${titles.size} titles"
                }
            Label(status, Modifier.padding(bottom = 4.dp), Muted, 14)
            val results: @Composable () -> Unit = {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (tv) 194.dp else 148.dp),
                    modifier = Modifier.fillMaxSize(),
                    state = grid,
                    contentPadding = PaddingValues(horizontal = if (tv) 10.dp else 0.dp, vertical = if (tv) 14.dp else 4.dp),
                    verticalArrangement = Arrangement.spacedBy(if (tv) 20.dp else 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (tv) 18.dp else 12.dp),
                ) {
                    itemsIndexed(titles, key = { _, item -> item.id }) { index, item ->
                        val target = restoreFocus && (model.resumeId == item.id || (model.resumeId == null && index == 0))
                        TitleCard(
                            model,
                            item,
                            downloads[item.id],
                            if (target) Modifier.focusRequester(initial) else Modifier,
                            { model.refresh(item.id) },
                            { details(item) },
                        )
                        if (target) {
                            LaunchedEffect(Unit) {
                                initial.requestFocus()
                                restoreFocus = false
                                model.resumeId = null
                            }
                        }
                    }
                }
            }
            if (tv) {
                results()
            } else {
                PullToRefreshBox(
                    isRefreshing = state.loading,
                    onRefresh = { model.refresh() },
                    modifier = Modifier.fillMaxSize(),
                ) { results() }
            }
        }
    }
}

@Composable
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
internal fun FilterStrip(
    filters: List<String>,
    current: String,
    choose: (String) -> Unit,
) {
    val tv = IsTV.current
    val row = rememberLazyListState()
    var tapped by remember { mutableStateOf<String?>(null) }
    val inset = if (tv) 12.dp else MobileMargin
    val gutter = with(LocalDensity.current) { inset.toPx() }
    val scrollSpec =
        remember(gutter) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(
                    offset: Float,
                    size: Float,
                    containerSize: Float,
                ): Float {
                    val right = containerSize - gutter
                    return when {
                        size > right - gutter -> offset - gutter
                        offset < gutter -> offset - gutter
                        offset + size > right -> offset + size - right
                        else -> 0f
                    }
                }
            }
        }
    CompositionLocalProvider(LocalBringIntoViewSpec provides scrollSpec) {
        // Put the gutters inside the scroll range. Only fade a side that has more content.
        LazyRow(
            modifier =
                Modifier.fillMaxWidth().focusGroup().drawWithContent {
                    drawContent()
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    val edge = inset.toPx()
                    val clear = Navy.copy(alpha = 0f)
                    val fadeLeft = if (rtl) row.canScrollForward else row.canScrollBackward
                    val fadeRight = if (rtl) row.canScrollBackward else row.canScrollForward
                    if (fadeLeft) {
                        drawRect(Brush.horizontalGradient(listOf(Navy, clear), endX = edge))
                    }
                    if (fadeRight) {
                        drawRect(Brush.horizontalGradient(listOf(clear, Navy), startX = size.width - edge))
                    }
                },
            state = row,
            contentPadding = PaddingValues(horizontal = inset, vertical = if (tv) 8.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(if (tv) 12.dp else 8.dp),
        ) {
            items(filters, key = { it }) { name ->
                val selected = name == current
                if (tv) {
                    androidx.tv.material3.FilterChip(selected, { choose(name) }) {
                        androidx.tv.material3.Text(name)
                    }
                } else {
                    val reveal = remember { BringIntoViewRequester() }
                    LaunchedEffect(selected, tapped) {
                        if (selected && tapped == name) {
                            reveal.bringIntoView()
                            tapped = null
                        }
                    }
                    FilterChip(
                        selected,
                        {
                            tapped = name
                            choose(name)
                        },
                        modifier = Modifier.bringIntoViewRequester(reveal),
                        label = {
                            // Measure the checkmark with the text before scrolling to the chip.
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (selected) Symbol(R.drawable.ic_check, null, Ice, 18)
                                Text(name)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TitleCard(
    model: HausModel,
    title: Title,
    download: Download?,
    modifier: Modifier,
    play: () -> Unit,
    details: () -> Unit,
) {
    val tv = IsTV.current
    val tint = if (title.audio) Ice else Steel
    val shape = RoundedCornerShape(16.dp)
    val content: @Composable ColumnScope.() -> Unit = {
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(Slate, Panel),
                    ),
                ).padding(if (tv) 10.dp else MobileGap),
        ) {
            Cover(model, title, Modifier.fillMaxWidth().height(if (tv) 116.dp else 104.dp))
            Spacer(Modifier.height(8.dp))
            Label(title.name, Modifier.heightIn(min = 46.dp), size = 17, bold = true, lines = 2)
            val meta = describe(title.artist, title.album, title.year)
            Label(meta.ifEmpty { title.folder.ifEmpty { title.category } }, color = Muted, size = 13, lines = 1)
            Row(Modifier.heightIn(min = if (tv) 30.dp else 32.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(R.drawable.ic_play_arrow, null, tint, 18)
                Label(
                    if (title.position > 0) "Resume  " + clock(title.position) else "Play",
                    Modifier.weight(1f),
                    tint,
                    13,
                    lines = 1,
                )
                if (download != null) {
                    val status =
                        when {
                            download.done -> "Saved"
                            download.failed -> "Failed"
                            else -> "${download.percent}%"
                        }
                    Label(status, color = Muted, size = 12, lines = 1)
                }
            }
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)) {
                if (title.position > 0) {
                    Box(Modifier.fillMaxSize().background(Muted.copy(alpha = .2f)))
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(
                                (title.position.toFloat() / title.duration.coerceAtLeast(1)).coerceIn(0f, 1f),
                            ).background(tint),
                    )
                }
            }
        }
    }
    if (tv) {
        androidx.tv.material3.Card(
            play,
            modifier,
            onLongClick = details,
            shape = TvCardDefaults.shape(shape = shape),
            border =
                TvCardDefaults.border(
                    focusedBorder = androidx.tv.material3.Border(BorderStroke(3.dp, Ice), shape = shape),
                ),
            content = content,
        )
    } else {
        Card(
            modifier.clip(shape).combinedClickable(
                onClickLabel = "Play",
                onClick = play,
                onLongClickLabel = "Title details",
                onLongClick = details,
            ),
            shape = shape,
            content = content,
        )
    }
}

@Composable
internal fun Cover(
    model: HausModel,
    item: Title,
    modifier: Modifier,
) {
    val base = model.base
    val cover by produceState<ImageBitmap?>(null, base, item.id, item.artwork) {
        value = null
        if (base.isNotBlank()) value = model.library.cover(base, item)?.asImageBitmap()
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Navy), contentAlignment = Alignment.Center) {
        val image = cover
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = if (model.sample) ContentScale.Crop else ContentScale.Fit)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val tint = if (item.audio) Ice else Steel
                Symbol(if (item.audio) R.drawable.ic_music else R.drawable.ic_movie, null, tint, 20)
                Label(item.format.uppercase(Locale.ROOT), color = tint, size = 13, bold = true)
            }
        }
    }
}
