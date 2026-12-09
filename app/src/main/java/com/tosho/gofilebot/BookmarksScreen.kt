package com.tosho.gofilebot

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** The bookmark icon next to a release title. Tap to save or remove the release. */
@Composable
internal fun BookmarkButton(item: FeedItem, colors: RowColors) {
    val on = BookmarkStore.marked[item.id] == true

    // A little pop when a bookmark is added (not when a row simply scrolls into view).
    val pop = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on != shown) {
            shown = on
            if (on) {
                pop.animateTo(1.45f, tween(90))
                pop.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = 500f))
            }
        }
    }

    Box(
        modifier = Modifier
            .tap { BookmarkStore.toggle(item) }
            .size(36.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (on) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
            contentDescription = if (on) "Remove bookmark" else "Bookmark",
            tint = if (on) colors.btnBg else colors.fg.copy(alpha = 0.7f),
            modifier = Modifier
                .size(26.dp)
                .graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                }
        )
    }
}

/** Left sidebar > Bookmarks: every release the user bookmarked, with download and play. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookmarksScreen(controller: FeedController, onPlay: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val activeState = DownloadCenter.active.collectAsState()
    val videosState = DownloadCenter.videos.collectAsState()
    var renameFiles by remember { mutableStateOf<List<DownloadedVideo>?>(null) }
    val onOpen = remember(uriHandler) { { url: String -> InAppBrowser.open(url) } }
    val onRename = remember { { files: List<DownloadedVideo> -> renameFiles = files } }

    // When Gofile refuses an in-app download: say why, then open the Gofile page instead.
    LaunchedEffect(Unit) {
        DownloadCenter.failures.collect { f ->
            Toast.makeText(context, f.message, Toast.LENGTH_LONG).show()
            if (f.url.isNotBlank()) InAppBrowser.open(f.url)
        }
    }

    val items = BookmarkStore.items

    if (items.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Rounded.BookmarkBorder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "No bookmarks yet",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Tap the bookmark next to a release title in Animetosho Feed to save it here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
        ) {
            item(contentType = "header") {
                Text(
                    items.size.toString() + (if (items.size == 1) " bookmark" else " bookmarks"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                )
            }
            itemsIndexed(
                items,
                key = { _, item -> item.id },
                contentType = { _, _ -> "bookmark" }
            ) { index, item ->
                BookmarkCard(
                    item = item,
                    even = index % 2 == 0,
                    controller = controller,
                    activeState = activeState,
                    videosState = videosState,
                    onOpen = onOpen,
                    onPlay = onPlay,
                    onRename = onRename,
                    modifier = Modifier.animateItemPlacement()
                )
            }
        }
    }

    renameFiles?.let { files ->
        RenameDialog(files = files, onDismiss = { renameFiles = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookmarkCard(
    item: FeedItem,
    even: Boolean,
    controller: FeedController,
    activeState: State<Map<String, DlState>>,
    videosState: State<List<DownloadedVideo>>,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onRename: (List<DownloadedVideo>) -> Unit,
    modifier: Modifier
) {
    val colors = rowColors(even)
    val info = remember(item.id) { TitleParser.parse(item.title, item.uploader) }
    val sizeText = remember(item.size) { TitleParser.formatSize(item.size) }
    val nyaaLink = item.nyaaUrl ?: TitleParser.nyaaSearch(item.title)

    // Wait a moment before touching the network, so rows that are flung past cost nothing.
    LaunchedEffect(item.id) {
        delay(250)
        controller.loadLookup(item)
    }

    val lookup = controller.lookups[item.id]
    val dl by remember(item.id) { derivedStateOf { activeState.value[item.id] } }
    val mine by remember(item.id) {
        derivedStateOf { videosState.value.filter { it.releaseId == item.id }.sortedBy { it.name } }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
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
                    .tap { ReleaseDetail.open(item.toshoUrl, item.title) }
                    .padding(end = 4.dp)
            )
            BookmarkButton(item, colors)
        }

        val tags = (info.tagLine + if (sizeText.isNotEmpty()) "  ·  " + sizeText else "").trim()
        if (tags.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                tags,
                color = colors.fg.copy(alpha = 0.8f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LinkChip("Tosho", colors) { onOpen(item.toshoUrl) }
                LinkChip("Nyaa", colors) { onOpen(nyaaLink) }
                LinkChip("MAL", colors) { onOpen(info.malUrl) }
            }
            Spacer(Modifier.size(8.dp))
            when (lookup) {
                is GofileLookup.Multi -> Text(
                    lookup.files.size.toString() + " files · open in feed",
                    color = colors.fg.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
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
                        urls = (lookup as? GofileLookup.Ready)?.urls,
                        dl = dl,
                        downloaded = mine,
                        colors = colors,
                        onDownload = { urls -> DownloadCenter.start(item.id, item.title, urls) },
                        onRename = { onRename(mine) }
                    )
                    val ready = (lookup as? GofileLookup.Ready)?.urls?.firstOrNull()
                    PlayButton(mine.isNotEmpty() || ready != null, colors) { onPlay(mine.firstOrNull()?.path ?: ready!!) }
                }
            }
        }
    }
}
