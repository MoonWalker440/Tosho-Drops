package com.tosho.gofilebot

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeedScreen(controller: FeedController, onPlay: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    // These are passed down as State objects and only read inside each row, so a download
    // progress tick redraws just that row instead of the whole list.
    val activeState = DownloadCenter.active.collectAsState()
    val videosState = DownloadCenter.videos.collectAsState()
    var renameFiles by remember { mutableStateOf<List<DownloadedVideo>?>(null) }
    val onOpen = remember(uriHandler) { { url: String -> InAppBrowser.open(url) } }
    val onRename = remember { { files: List<DownloadedVideo> -> renameFiles = files } }
    var menuItem by remember { mutableStateOf<FeedItem?>(null) }
    val onMenu = remember { { item: FeedItem -> menuItem = item } }

    // When Gofile refuses an in-app download: say why, then open the Gofile page instead.
    val context = LocalContext.current

    // Releases newer than the newest one seen at the last visit get a divider above the older ones.
    val lastSeen = remember { FeedMarks.get(context) }
    DisposableEffect(Unit) {
        onDispose {
            controller.items.firstOrNull()?.id?.toLongOrNull()?.let { FeedMarks.set(context, it) }
        }
    }
    LaunchedEffect(Unit) {
        DownloadCenter.failures.collect { f ->
            Toast.makeText(context, f.message, Toast.LENGTH_LONG).show()
            if (f.url.isNotBlank()) InAppBrowser.open(f.url)
        }
    }

    LaunchedEffect(Unit) {
        if (controller.items.isEmpty()) controller.loadMore()
    }

    val visible = controller.visible()

    // While searching, keep reading pages until enough rows match (or the feed ends).
    LaunchedEffect(controller.query, visible.size, controller.loading, controller.items.size) {
        if (!controller.loading && !controller.endReached && controller.error == null &&
            controller.wantsMoreForSearch(visible.size)
        ) controller.loadMore()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        AnimatedVisibility(
            visible = controller.searchOpen,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                SearchBar(controller)
                Spacer(Modifier.height(8.dp))
            }
        }

        LazyColumn(
            state = controller.listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
        ) {
            val plain = controller.query.isBlank() && !controller.filtersActive
            val newCount = if (lastSeen > 0 && plain) visible.takeWhile { (it.id.toLongOrNull() ?: 0L) > lastSeen }.size else 0
            itemsIndexed(
                visible.take(newCount),
                key = { _, item -> item.id },
                contentType = { _, _ -> "release" }
            ) { index, item ->
                FeedCard(
                    item = item,
                    even = index % 2 == 0,
                    nearEnd = false,
                    controller = controller,
                    activeState = activeState,
                    videosState = videosState,
                    onOpen = onOpen,
                    onPlay = onPlay,
                    onRename = onRename,
                    onMenu = onMenu,
                    modifier = Modifier.animateItemPlacement()
                )
            }
            if (newCount > 0 && newCount < visible.size) {
                item(key = "new-divider", contentType = "divider") {
                    Text(
                        newCount.toString() + (if (newCount == 1) " new release" else " new releases") + " since your last visit",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    )
                }
            }
            itemsIndexed(
                visible.drop(newCount),
                key = { _, item -> item.id },
                contentType = { _, _ -> "release" }
            ) { i, item ->
                val index = i + newCount
                FeedCard(
                    item = item,
                    even = index % 2 == 0,
                    nearEnd = index >= visible.size - 4,
                    controller = controller,
                    activeState = activeState,
                    videosState = videosState,
                    onOpen = onOpen,
                    onPlay = onPlay,
                    onRename = onRename,
                    onMenu = onMenu,
                    // Rows glide to their new place when a search filters the list.
                    modifier = Modifier.animateItemPlacement()
                )
            }
            item(contentType = "footer") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        controller.loading -> CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        controller.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(controller.error ?: "", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                            TextButton(onClick = { controller.loadMore() }) {
                                Text("Retry", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        controller.endReached -> Text(
                            if (visible.isEmpty() && controller.query.isNotBlank()) "No releases match your search"
                            else "That's everything for now",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }

    renameFiles?.let { files ->
        RenameDialog(files = files, onDismiss = { renameFiles = null })
    }

    menuItem?.let { item ->
        val show = Rules.showOf(item.title)
        val following = Rules.isFollowing(item.title)
        val ripper = item.uploader
        AlertDialog(
            onDismissRequest = { menuItem = null },
            title = { Text(item.title, maxLines = 3, fontSize = 15.sp, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    TextButton(onClick = {
                        menuItem = null
                        ReleaseDetail.open(item.toshoUrl, item.title)
                    }) { Text("Open details") }
                    if (show.isNotBlank()) {
                        TextButton(onClick = {
                            menuItem = null
                            if (following) Rules.unfollow(item.title) else Rules.follow(item.title)
                            Toast.makeText(
                                context,
                                if (following) "Unfollowed $show" else "Following $show - you'll be notified of new episodes",
                                Toast.LENGTH_SHORT
                            ).show()
                        }) { Text(if (following) "Unfollow \"$show\"" else "Follow \"$show\"") }
                    }
                    if (ripper.isNotBlank()) {
                        TextButton(onClick = {
                            menuItem = null
                            Rules.ignore(ripper)
                            Toast.makeText(context, "Hiding releases from $ripper", Toast.LENGTH_SHORT).show()
                        }) { Text("Ignore ripper \"$ripper\"") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuItem = null }) { Text("Close") } }
        )
    }
}

/** Remembers the newest release seen on the feed, to show what is new next time. */
private object FeedMarks {
    private const val FILE = "tosho_feed_marks"
    fun get(context: android.content.Context): Long =
        try { context.getSharedPreferences(FILE, 0).getLong("last_seen", 0L) } catch (e: Exception) { 0L }

    fun set(context: android.content.Context, id: Long) {
        try { context.getSharedPreferences(FILE, 0).edit().putLong("last_seen", id).apply() } catch (e: Exception) { }
    }
}

/**
 * One release card:
 *   title (full width)
 *   #uploader #1080p #x265 - 1.18 GB
 *   [Tosho] [Nyaa] [MAL] [Gofile]          (download) (play)
 * Multi-file releases get a "N files" toggle that unfolds one row per file.
 */
@Composable
private fun FeedCard(
    item: FeedItem,
    even: Boolean,
    nearEnd: Boolean,
    controller: FeedController,
    activeState: State<Map<String, DlState>>,
    videosState: State<List<DownloadedVideo>>,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onRename: (List<DownloadedVideo>) -> Unit,
    onMenu: (FeedItem) -> Unit,
    modifier: Modifier
) {
    val colors = rowColors(even)
    val info = controller.info(item)
    val firstTime = remember(item.id) { controller.firstShow(item.id) }
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }

    // Wait a moment before touching the network, so rows that are flung past cost nothing.
    LaunchedEffect(item.id) {
        delay(250)
        controller.loadLookup(item)
    }
    LaunchedEffect(item.id, nearEnd) {
        if (nearEnd) controller.loadMore()
    }

    val lookup = controller.lookups[item.id]
    val dl by remember(item.id) { derivedStateOf { activeState.value[item.id] } }
    val mine by remember(item.id) {
        derivedStateOf { videosState.value.filter { it.releaseId == item.id }.sortedBy { it.name } }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .appear(firstTime)
            .background(colors.bg, CardShape)
            .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                item.title,
                color = colors.fg,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .tap(onLongClick = { onMenu(item) }) { ReleaseDetail.open(item.toshoUrl, item.title) }
                    .padding(end = 4.dp)
            )
            BookmarkButton(item, colors)
        }
        Spacer(Modifier.height(8.dp))
        TagRow(item, info, colors) { tag -> controller.toggleTag(tag) }
        if (PlaybackStore.isWatched(item.title)) {
            Spacer(Modifier.height(4.dp))
            Text(
                "\u2713 Watched",
                color = colors.fg.copy(alpha = 0.75f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            LinkRow(Modifier.weight(1f), item, info, lookup, colors, onOpen)
            Spacer(Modifier.width(8.dp))
            AnimatedContent(
                targetState = lookup,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                // Waiting and Ready share a slot: the download button animates that change itself.
                contentKey = {
                    when (it) {
                        is GofileLookup.Multi -> 1
                        is GofileLookup.None -> 2
                        is GofileLookup.Error -> 3
                        else -> 0
                    }
                },
                contentAlignment = Alignment.CenterEnd,
                label = "lookup"
            ) { l ->
                when (l) {
                    is GofileLookup.Multi -> FilesToggle(l.files.size, expanded, colors) { expanded = !expanded }
                    is GofileLookup.None -> Text(
                        "No DDL",
                        color = colors.fg.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    is GofileLookup.Error -> RoundButton(
                        Icons.Rounded.Refresh,
                        "Retry",
                        Color.Transparent,
                        colors.fg,
                        border = colors.fg.copy(alpha = 0.5f)
                    ) { controller.ensureLookup(item) }
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        DownloadButton(
                            urls = (l as? GofileLookup.Ready)?.urls,
                            dl = dl,
                            downloaded = mine,
                            colors = colors,
                            onDownload = { urls -> DownloadCenter.start(item.id, item.title, urls) },
                            onRename = { onRename(mine) }
                        )
                        val ready = (l as? GofileLookup.Ready)?.urls?.firstOrNull()
                        PlayButton(mine.isNotEmpty() || ready != null, colors) { onPlay(mine.firstOrNull()?.path ?: ready!!) }
                    }
                }
            }
        }

        val multi = lookup as? GofileLookup.Multi
        AnimatedVisibility(
            visible = multi != null && expanded,
            enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                multi?.files?.forEach { file ->
                    key(file.id) {
                        SubRow(file, even, controller, activeState, videosState, onOpen, onPlay, onRename)
                    }
                }
            }
        }
    }
}

/** #uploader (filled, tap to search) #1080p #x265 - size. Long-press any tag to copy them all. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagRow(item: FeedItem, info: TitleInfo, colors: RowColors, onTag: (String) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copyTags = {
        clipboard.setText(AnnotatedString(info.tagLine))
        Toast.makeText(context, "Copied: " + info.tagLine, Toast.LENGTH_SHORT).show()
    }
    val sizeText = remember(item.size) { TitleParser.formatSize(item.size) }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        info.tags.forEach { tag ->
            if (tag.kind == TagKind.UPLOADER) {
                Text(
                    tag.text,
                    color = colors.btnFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .tap(onLongClick = copyTags, onClick = { onTag(tag.text) })
                        .background(colors.btnBg, RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                )
            } else {
                Text(
                    tag.text,
                    color = colors.fg.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .tap(onLongClick = copyTags, onClick = { onTag(tag.text) })
                        .background(colors.fg.copy(alpha = 0.08f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        if (sizeText.isNotEmpty()) {
            Text(
                sizeText,
                color = colors.fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
            )
        }
    }
}

/** Tosho - Nyaa - MAL, plus Gofile which slides in once the direct link is found. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkRow(
    modifier: Modifier,
    item: FeedItem,
    info: TitleInfo,
    lookup: GofileLookup?,
    colors: RowColors,
    onOpen: (String) -> Unit
) {
    val nyaaLink = item.nyaaUrl ?: TitleParser.nyaaSearch(item.title)
    val ready = lookup as? GofileLookup.Ready
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LinkChip("Tosho", colors) { onOpen(item.toshoUrl) }
        LinkChip("Nyaa", colors) { onOpen(nyaaLink) }
        LinkChip("MAL", colors) { onOpen(info.malUrl) }
        AnimatedVisibility(
            visible = ready != null,
            enter = expandHorizontally() + fadeIn() + scaleIn(initialScale = 0.6f),
            exit = fadeOut()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .tap { ready?.let { onOpen(it.urls.first()) } }
                    .background(colors.btnBg, RoundedCornerShape(50))
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                Icon(Icons.Rounded.Link, contentDescription = null, tint = colors.btnFg, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    if (ready != null && ready.urls.size > 1) "Gofile x" + ready.urls.size else "Gofile",
                    color = colors.btnFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun FilesToggle(count: Int, expanded: Boolean, colors: RowColors, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (expanded) 180f else 0f, spring(dampingRatio = 0.6f), label = "chevron")
    Row(
        modifier = Modifier
            .tap(onClick = onClick)
            .background(colors.btnBg, RoundedCornerShape(50))
            .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            count.toString() + " files",
            color = colors.btnFg,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "Hide files" else "Show files",
            tint = colors.btnFg,
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer { rotationZ = turn }
        )
    }
}

/** One file of an expanded multi-file release, in the opposite colour of its card. */
@Composable
private fun SubRow(
    file: MultiFile,
    parentEven: Boolean,
    controller: FeedController,
    activeState: State<Map<String, DlState>>,
    videosState: State<List<DownloadedVideo>>,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onRename: (List<DownloadedVideo>) -> Unit
) {
    val colors = rowColors(!parentEven)
    val name = file.name
    val dl by remember(file.id) { derivedStateOf { activeState.value[file.id] } }
    val mine by remember(file.id) {
        derivedStateOf { videosState.value.filter { it.releaseId == file.id }.sortedBy { it.name } }
    }


    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bg, RoundedCornerShape(16.dp))
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            color = colors.fg,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        RoundButton(
            Icons.Rounded.Link,
            "Gofile link",
            Color.Transparent,
            colors.fg,
            border = colors.fg.copy(alpha = 0.4f),
            size = 38.dp
        ) { onOpen(file.url) }
        Spacer(Modifier.width(8.dp))
        DownloadButton(
            urls = listOf(file.url),
            dl = dl,
            downloaded = mine,
            colors = colors,
            onDownload = { urls -> DownloadCenter.start(file.id, name, urls) },
            onRename = { onRename(mine) }
        )
        PlayButton(true, colors) { onPlay(mine.firstOrNull()?.path ?: file.url) }
    }
}

@Composable
private fun SearchBar(controller: FeedController) {
    val focus = remember { FocusRequester() }
    val primary = MaterialTheme.colorScheme.primary
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = controller.query,
            onValueChange = { controller.updateQuery(it) },
            placeholder = { Text("Search titles or #hashtags", fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = primary) },
            trailingIcon = {
                IconButton(onClick = { controller.closeSearch() }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close search", tint = primary)
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { controller.updateQuery(controller.query) }),
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
        )

        // Quick hashtags from the releases on screen. Tap to add / remove.
        val chosen = TitleParser.searchTokens(controller.query)
        val tags = controller.suggestions()
        if (tags.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                tags.forEach { tag ->
                    val on = chosen.contains(tag.trimStart('#').lowercase())
                    Text(
                        tag,
                        color = if (on) Color.Black else primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .tap { controller.toggleTag(tag) }
                            .background(if (on) primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Quick filters: quality, dual audio, and releases that have a Gofile link.
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            @Composable
            fun Pill(label: String, on: Boolean, click: () -> Unit) {
                Text(
                    label,
                    color = if (on) Color.Black else MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .tap { click() }
                        .background(if (on) primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            listOf("4K", "1080p", "720p", "480p").forEach { r ->
                Pill(r, controller.resFilter.equals(r, true)) { controller.setResFilter(r) }
            }
            Pill("Dual audio", controller.dualOnly) { controller.toggleDual() }
            Pill("Gofile only", controller.gofileOnly) { controller.toggleGofile() }
        }
    }
}
