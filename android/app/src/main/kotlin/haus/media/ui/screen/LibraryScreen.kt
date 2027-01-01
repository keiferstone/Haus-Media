package haus.media.ui.screen

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import haus.media.HausAndroidViewModel
import haus.media.R
import haus.media.data.Download
import haus.media.data.forLibrary
import haus.media.model.BrowseEntry
import haus.media.model.CatalogState
import haus.media.model.CollectionKind
import haus.media.model.DOWNLOADS_ENDPOINT
import haus.media.model.FOLDER_FILTER
import haus.media.model.MOVIES_FILTER
import haus.media.model.MUSIC_FILTER
import haus.media.model.SHOWS_FILTER
import haus.media.model.Title
import haus.media.model.alphabetGroup
import haus.media.model.browseEntries
import haus.media.model.collectionEntries
import haus.media.model.formatDurationClock
import haus.media.model.joinMetadataFields
import haus.media.model.matching
import haus.media.model.seasonKey
import haus.media.ui.component.Action
import haus.media.ui.component.CastButton
import haus.media.ui.component.Cover
import haus.media.ui.component.GlyphButton
import haus.media.ui.component.Input
import haus.media.ui.component.Label
import haus.media.ui.component.MobileBar
import haus.media.ui.component.Symbol
import haus.media.ui.theme.Ice
import haus.media.ui.theme.LocalIsTv
import haus.media.ui.theme.MobileGap
import haus.media.ui.theme.MobileMargin
import haus.media.ui.theme.Muted
import haus.media.ui.theme.Navy
import haus.media.ui.theme.Panel
import haus.media.ui.theme.Slate
import haus.media.ui.theme.Steel
import kotlinx.coroutines.launch
import androidx.tv.material3.CardDefaults as TvCardDefaults

@Composable
internal fun LibraryScreen(
    viewModel: HausAndroidViewModel,
    catalogState: CatalogState,
    gridState: LazyGridState,
    onOpenSettings: () -> Unit,
    onOpenDetails: (Title) -> Unit,
) {
    val isTv = LocalIsTv.current
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val downloadedIds =
        remember(downloadStates, viewModel.libraryEndpoint) {
            downloadStates.forLibrary(viewModel.libraryEndpoint).keys
        }
    val filteredTitles =
        remember(catalogState.titles, viewModel.activeFilter, viewModel.searchQuery, downloadedIds) {
            catalogState.titles.matching(viewModel.activeFilter, viewModel.searchQuery, downloadedIds)
        }
    val grouped = viewModel.searchQuery.isBlank() && viewModel.activeFilter != "Recent"
    val rootEntries = remember(filteredTitles, grouped) { browseEntries(filteredTitles, grouped) }
    val collection = rootEntries.filterIsInstance<BrowseEntry.Collection>().firstOrNull { it.key == viewModel.browseCollectionKey }
    val entries =
        if (collection != null) {
            collectionEntries(collection, viewModel.browseSeason)
        } else {
            rootEntries
        }
    val availableFilters =
        if (downloadedIds.isEmpty() || viewModel.libraryEndpoint == DOWNLOADS_ENDPOINT) {
            catalogState.filters
        } else {
            catalogState.filters.take(2) + "Downloaded" + catalogState.filters.drop(2)
        }
    LaunchedEffect(downloadedIds.isEmpty()) {
        if (downloadedIds.isEmpty() && viewModel.activeFilter == "Downloaded") viewModel.activeFilter = "All"
    }
    val coroutineScope = rememberCoroutineScope()
    val initialFocusRequester = remember { FocusRequester() }
    var shouldRestoreFocus by remember { mutableStateOf(isTv) }
    val scrollToTop: () -> Unit = { coroutineScope.launch { gridState.scrollToItem(0) } }
    val isDownloads = viewModel.libraryEndpoint == DOWNLOADS_ENDPOINT
    val goBack: () -> Unit = {
        when {
            viewModel.browseSeason != null -> viewModel.browseSeason = null
            viewModel.browseCollectionKey != null -> viewModel.browseCollectionKey = null
            isDownloads -> viewModel.switchLibrary("")
        }
        viewModel.resumeFocusTitleId = null
        shouldRestoreFocus = isTv
        scrollToTop()
    }
    BackHandler(enabled = isDownloads || viewModel.browseCollectionKey != null, onBack = goBack)
    Scaffold(
        containerColor = Navy,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            if (isTv) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isDownloads || viewModel.browseCollectionKey != null) {
                        GlyphButton(R.drawable.ic_arrow_back, stringResource(R.string.action_back), onClick = goBack)
                    }
                    Label(stringResource(R.string.brand_wordmark), Modifier.weight(1f), Steel, fontSizeSp = 23, isBold = true, maxLines = 1)
                    if (viewModel.isSampleLibrary) Action(stringResource(R.string.library_exit_sample)) { viewModel.switchLibrary("") }
                    Action(stringResource(R.string.action_refresh)) { viewModel.refresh() }
                    if (!isDownloads) {
                        Action(stringResource(R.string.action_settings), onClick = onOpenSettings)
                    }
                }
            } else {
                MobileBar(
                    title = {
                        Label(stringResource(R.string.brand_wordmark), color = Steel, fontSizeSp = 23, isBold = true, maxLines = 1)
                    },
                    navigation = {
                        if (isDownloads || viewModel.browseCollectionKey != null) {
                            GlyphButton(R.drawable.ic_arrow_back, stringResource(R.string.action_back), onClick = goBack)
                        }
                    },
                    actions = {
                        if (viewModel.isSampleLibrary) {
                            TextButton({ viewModel.switchLibrary("") }) { Text(stringResource(R.string.library_exit_sample)) }
                        }
                        if (!isDownloads) {
                            GlyphButton(R.drawable.ic_settings, stringResource(R.string.action_settings), onClick = onOpenSettings)
                        }
                        CastButton(viewModel)
                    },
                )
            }
        },
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            val horizontalMargin = if (isTv) 6.dp else MobileMargin
            Box(Modifier.padding(horizontal = horizontalMargin)) {
                Input(viewModel.searchQuery, stringResource(R.string.library_search_hint), isSearch = true) { updatedQuery ->
                    viewModel.searchQuery = updatedQuery
                    viewModel.browseCollectionKey = null
                    viewModel.browseSeason = null
                    scrollToTop()
                }
            }
            FilterStrip(availableFilters, viewModel.activeFilter) { selectedFilter ->
                viewModel.activeFilter = selectedFilter
                viewModel.browseCollectionKey = null
                viewModel.browseSeason = null
                scrollToTop()
            }
            Column(Modifier.fillMaxSize().padding(horizontal = horizontalMargin)) {
                val statusMessage =
                    when {
                        catalogState.isLoading -> stringResource(R.string.library_updating)
                        catalogState.errorMessage != null -> catalogState.errorMessage
                        catalogState.titles.isEmpty() && viewModel.libraryEndpoint == DOWNLOADS_ENDPOINT ->
                            stringResource(R.string.library_no_downloads)
                        catalogState.titles.isEmpty() -> stringResource(R.string.library_empty)
                        filteredTitles.isEmpty() -> stringResource(R.string.library_no_matches)
                        else -> {
                            val count =
                                if (collection == null) {
                                    filteredTitles.size
                                } else if (viewModel.browseSeason == null) {
                                    collection.titles.size
                                } else {
                                    collection.titles.count { seasonKey(it.season) == viewModel.browseSeason }
                                }
                            pluralStringResource(R.plurals.library_title_count, count, count)
                        }
                    }
                Label(statusMessage, Modifier.padding(bottom = 4.dp), Muted, fontSizeSp = 14)
                if (collection != null) {
                    Label(
                        listOfNotNull(
                            collection.name,
                            viewModel.browseSeason?.let { stringResource(R.string.library_season, it) },
                        ).joinToString(" · "),
                        Modifier.padding(vertical = 8.dp),
                        Ice,
                        fontSizeSp = 20,
                        isBold = true,
                    )
                }
                val titleGrid: @Composable () -> Unit = {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(if (isTv) 194.dp else 148.dp),
                        modifier = Modifier.fillMaxSize(),
                        state = gridState,
                        contentPadding = PaddingValues(horizontal = if (isTv) 10.dp else 0.dp, vertical = if (isTv) 14.dp else 4.dp),
                        verticalArrangement = Arrangement.spacedBy(if (isTv) 20.dp else 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(if (isTv) 18.dp else 12.dp),
                    ) {
                        entries.forEachIndexed { index, entry ->
                            val group = if (collection == null && viewModel.activeFilter != "Recent") alphabetGroup(entry.name) else null
                            val previous = entries.getOrNull(index - 1)?.let { alphabetGroup(it.name) }
                            if (group != null && group != previous) {
                                item(key = "header:$group:$index", span = { GridItemSpan(maxLineSpan) }) {
                                    Label(group, color = Steel, fontSizeSp = 20, isBold = true)
                                }
                            }
                            item(key = entry.key) {
                                val isFocusTarget =
                                    shouldRestoreFocus &&
                                        (
                                            (entry is BrowseEntry.Media && viewModel.resumeFocusTitleId == entry.title.id) ||
                                                (viewModel.resumeFocusTitleId == null && index == 0)
                                        )
                                val modifier = if (isFocusTarget) Modifier.focusRequester(initialFocusRequester) else Modifier
                                when (entry) {
                                    is BrowseEntry.Media ->
                                        TitleCard(
                                            viewModel = viewModel,
                                            title = entry.title,
                                            download = downloadStates[entry.title.id],
                                            modifier = modifier,
                                            onPlay = { viewModel.refresh(entry.title.id) },
                                            onShowDetails = { onOpenDetails(entry.title) },
                                        )
                                    is BrowseEntry.Collection ->
                                        CollectionCard(
                                            viewModel,
                                            entry.titles.first(),
                                            entry.name,
                                            stringResource(
                                                if (entry.kind ==
                                                    CollectionKind.SERIES
                                                ) {
                                                    R.string.library_series
                                                } else {
                                                    R.string.library_album
                                                },
                                            ),
                                            modifier,
                                        ) {
                                            viewModel.browseCollectionKey = entry.key
                                            viewModel.browseSeason = null
                                            viewModel.resumeFocusTitleId = null
                                            shouldRestoreFocus = isTv
                                            scrollToTop()
                                        }
                                    is BrowseEntry.Season ->
                                        CollectionCard(
                                            viewModel,
                                            entry.titles.first(),
                                            stringResource(R.string.library_season, entry.number),
                                            "",
                                            modifier,
                                        ) {
                                            viewModel.browseSeason = entry.number
                                            viewModel.resumeFocusTitleId = null
                                            shouldRestoreFocus = isTv
                                            scrollToTop()
                                        }
                                }
                                if (isFocusTarget) {
                                    LaunchedEffect(Unit) {
                                        initialFocusRequester.requestFocus()
                                        shouldRestoreFocus = false
                                        viewModel.resumeFocusTitleId = null
                                    }
                                }
                            }
                        }
                    }
                }
                if (isTv) {
                    titleGrid()
                } else {
                    PullToRefreshBox(
                        isRefreshing = catalogState.isPullRefreshing,
                        onRefresh = { viewModel.refresh(isPullRefresh = true) },
                        modifier = Modifier.fillMaxSize(),
                    ) { titleGrid() }
                }
            }
        }
    }
}

@Composable
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
internal fun FilterStrip(
    filters: List<String>,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
) {
    val isTv = LocalIsTv.current
    val listState = rememberLazyListState()
    var lastTappedFilter by remember { mutableStateOf<String?>(null) }
    var foldersExpanded by remember { mutableStateOf(false) }
    val folderFilters = filters.filter { it.startsWith(FOLDER_FILTER) }
    val horizontalInset = if (isTv) 12.dp else MobileMargin
    val gutterPixels = with(LocalDensity.current) { horizontalInset.toPx() }
    val bringIntoViewSpec =
        remember(gutterPixels) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(
                    offset: Float,
                    size: Float,
                    containerSize: Float,
                ): Float {
                    val rightEdge = containerSize - gutterPixels
                    return when {
                        size > rightEdge - gutterPixels -> offset - gutterPixels
                        offset < gutterPixels -> offset - gutterPixels
                        offset + size > rightEdge -> offset + size - rightEdge
                        else -> 0f
                    }
                }
            }
        }
    CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec) {
        // Put the gutters inside the scroll range. Only fade a side that has more content.
        LazyRow(
            modifier =
                Modifier.fillMaxWidth().focusGroup().drawWithContent {
                    drawContent()
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    val fadeWidthPixels = horizontalInset.toPx()
                    val transparentNavy = Navy.copy(alpha = 0f)
                    val shouldFadeLeft = if (isRtl) listState.canScrollForward else listState.canScrollBackward
                    val shouldFadeRight = if (isRtl) listState.canScrollBackward else listState.canScrollForward
                    if (shouldFadeLeft) {
                        drawRect(Brush.horizontalGradient(listOf(Navy, transparentNavy), endX = fadeWidthPixels))
                    }
                    if (shouldFadeRight) {
                        drawRect(Brush.horizontalGradient(listOf(transparentNavy, Navy), startX = size.width - fadeWidthPixels))
                    }
                },
            state = listState,
            contentPadding = PaddingValues(horizontal = horizontalInset, vertical = if (isTv) 8.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(if (isTv) 12.dp else 8.dp),
        ) {
            items(filters.filterNot { it.startsWith(FOLDER_FILTER) }, key = { it }) { filterName ->
                val isSelected = filterName == selectedFilter
                val label =
                    when (filterName) {
                        MOVIES_FILTER -> stringResource(R.string.library_filter_movies)
                        SHOWS_FILTER -> stringResource(R.string.library_filter_shows)
                        MUSIC_FILTER -> stringResource(R.string.library_filter_music)
                        "Recent" -> stringResource(R.string.library_filter_recent)
                        else -> filterName
                    }
                if (isTv) {
                    androidx.tv.material3.FilterChip(isSelected, { onSelectFilter(filterName) }) {
                        androidx.tv.material3.Text(label)
                    }
                } else {
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    LaunchedEffect(isSelected, lastTappedFilter) {
                        if (isSelected && lastTappedFilter == filterName) {
                            bringIntoViewRequester.bringIntoView()
                            lastTappedFilter = null
                        }
                    }
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            lastTappedFilter = filterName
                            onSelectFilter(filterName)
                        },
                        modifier = Modifier.bringIntoViewRequester(bringIntoViewRequester),
                        label = {
                            // Measure the checkmark with the text before scrolling to the chip.
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (isSelected) Symbol(R.drawable.ic_check, null, Ice, sizeDp = 18)
                                Text(label)
                            }
                        },
                    )
                }
            }
            if (folderFilters.isNotEmpty()) {
                item(key = "folders-menu") {
                    val selectedFolder = selectedFilter.takeIf { it in folderFilters }
                    val label =
                        selectedFolder?.let {
                            stringResource(R.string.library_filter_folder, it.removePrefix(FOLDER_FILTER))
                        } ?: stringResource(R.string.library_filter_folders)
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    val menuFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(selectedFolder, lastTappedFilter) {
                        if (!isTv && selectedFolder != null && lastTappedFilter == selectedFolder) {
                            bringIntoViewRequester.bringIntoView()
                            lastTappedFilter = null
                        }
                    }
                    Box(Modifier.bringIntoViewRequester(bringIntoViewRequester)) {
                        if (isTv) {
                            androidx.tv.material3.FilterChip(selectedFolder != null, { foldersExpanded = true }) {
                                androidx.tv.material3.Text(label)
                            }
                        } else {
                            FilterChip(
                                selected = selectedFolder != null,
                                onClick = { foldersExpanded = true },
                                label = { Text(label) },
                            )
                        }
                        DropdownMenu(expanded = foldersExpanded, onDismissRequest = { foldersExpanded = false }) {
                            folderFilters.forEachIndexed { index, folder ->
                                val focusTarget = isTv && (folder == selectedFolder || selectedFolder == null && index == 0)
                                DropdownMenuItem(
                                    text = { Text(folder.removePrefix(FOLDER_FILTER)) },
                                    onClick = {
                                        foldersExpanded = false
                                        lastTappedFilter = folder
                                        onSelectFilter(folder)
                                    },
                                    modifier = if (focusTarget) Modifier.focusRequester(menuFocusRequester) else Modifier,
                                )
                                if (focusTarget) {
                                    LaunchedEffect(Unit) { menuFocusRequester.requestFocus() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
private fun CollectionCard(
    viewModel: HausAndroidViewModel,
    cover: Title,
    name: String,
    subtitle: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val isTv = LocalIsTv.current
    val shape = RoundedCornerShape(16.dp)
    val content: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Slate, Panel))).padding(if (isTv) 10.dp else MobileGap)) {
            Cover(viewModel, cover, Modifier.fillMaxWidth().height(if (isTv) 116.dp else 104.dp), contentScale = ContentScale.Crop)
            Spacer(Modifier.height(8.dp))
            Label(name, Modifier.heightIn(min = 46.dp), fontSizeSp = 17, isBold = true, maxLines = 2)
            Label(subtitle, color = Muted, fontSizeSp = 13, maxLines = 1)
        }
    }
    if (isTv) {
        androidx.tv.material3.Card(
            onClick = onClick,
            modifier = modifier,
            shape = TvCardDefaults.shape(shape = shape),
            border = TvCardDefaults.border(focusedBorder = androidx.tv.material3.Border(BorderStroke(3.dp, Ice), shape = shape)),
            content = content,
        )
    } else {
        Card(onClick = onClick, modifier = modifier, shape = shape, content = content)
    }
}

@Composable
private fun TitleCard(
    viewModel: HausAndroidViewModel,
    title: Title,
    download: Download?,
    modifier: Modifier,
    onPlay: () -> Unit,
    onShowDetails: () -> Unit,
) {
    val isTv = LocalIsTv.current
    val accentColor = if (title.isAudio) Ice else Steel
    val cardShape = RoundedCornerShape(16.dp)
    val playLabel = stringResource(R.string.action_play)
    val detailsLabel = stringResource(R.string.library_action_details)
    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(Slate, Panel)))
                .padding(if (isTv) 10.dp else MobileGap),
        ) {
            Cover(
                viewModel = viewModel,
                title = title,
                modifier = Modifier.fillMaxWidth().height(if (isTv) 116.dp else 104.dp),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.height(8.dp))
            Label(title.name, Modifier.heightIn(min = 46.dp), fontSizeSp = 17, isBold = true, maxLines = 2)
            val metadataSummary = joinMetadataFields(title.artist, title.album, title.year)
            Label(
                metadataSummary.ifEmpty { title.folder.ifEmpty { title.category } },
                color = Muted,
                fontSizeSp = 13,
                maxLines = 1,
            )
            Row(Modifier.heightIn(min = if (isTv) 30.dp else 32.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(R.drawable.ic_play_arrow, null, accentColor, sizeDp = 18)
                Label(
                    text =
                        if (title.position > 0) {
                            stringResource(R.string.library_resume_at, formatDurationClock(title.position))
                        } else {
                            playLabel
                        },
                    modifier = Modifier.weight(1f),
                    color = accentColor,
                    fontSizeSp = 13,
                    maxLines = 1,
                )
                if (download != null) {
                    val downloadStatus =
                        when {
                            download.isDone -> stringResource(R.string.library_download_saved)
                            download.hasFailed -> stringResource(R.string.library_download_failed)
                            else -> "${download.progressPercent}%"
                        }
                    Label(downloadStatus, color = Muted, fontSizeSp = 12, maxLines = 1)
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
                            ).background(accentColor),
                    )
                }
            }
        }
    }
    if (isTv) {
        androidx.tv.material3.Card(
            onClick = onPlay,
            modifier = modifier,
            onLongClick = onShowDetails,
            shape = TvCardDefaults.shape(shape = cardShape),
            border =
                TvCardDefaults.border(
                    focusedBorder = androidx.tv.material3.Border(BorderStroke(3.dp, Ice), shape = cardShape),
                ),
            content = cardContent,
        )
    } else {
        Card(
            modifier =
                modifier.clip(cardShape).combinedClickable(
                    onClickLabel = playLabel,
                    onClick = onPlay,
                    onLongClickLabel = detailsLabel,
                    onLongClick = onShowDetails,
                ),
            shape = cardShape,
            content = cardContent,
        )
    }
}
