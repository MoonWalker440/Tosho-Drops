package com.tosho.gofilebot

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import java.io.File

// Column widths of the table (they add up to 1.0)
private const val W_TITLE = 0.34f
private const val W_MDL = 0.13f
private const val W_DDL = 0.12f
private const val W_DOWNLOAD = 0.27f
private const val W_WATCH = 0.14f

private val OnLimeText = Color(0xFF0B0F00)
private val OnDarkText = Color(0xFFECECEE)

@Immutable
private data class RowColors(val bg: Color, val fg: Color, val btnBg: Color, val btnFg: Color)

/** Yellow box, then dark box, then yellow ... */
@Composable
private fun rowColors(even: Boolean): RowColors {
    val dark = MaterialTheme.colorScheme.surfaceVariant
    return remember(even, dark) {
        if (even) RowColors(Lime, OnLimeText, Color.Black, Lime)
        else RowColors(dark, OnDarkText, Lime, Color.Black)
    }
}

@Composable
fun FeedScreen(controller: FeedController, onPlay: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    // These are passed down as State objects and only read inside each row, so a download
    // progress tick redraws just that row instead of the whole list (this is what keeps
    // scrolling smooth while something is downloading).
    val activeState = DownloadCenter.active.collectAsState()
    val videosState = DownloadCenter.videos.collectAsState()
    var renameFiles by remember { mutableStateOf<List<DownloadedVideo>?>(null) }
    val onOpen = remember(uriHandler) { { url: String -> uriHandler.openUri(url) } }
    val onRename = remember { { files: List<DownloadedVideo> -> renameFiles = files } }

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
        if (controller.searchOpen) {
            SearchBar(controller)
            Spacer(Modifier.height(8.dp))
        }
        TableHeader()
        Spacer(Modifier.height(8.dp))

        LazyColumn(
            state = controller.listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            itemsIndexed(
                visible,
                key = { _, item -> item.id },
                contentType = { _, _ -> "release" }
            ) { index, item ->
                FeedCard(
                    item = item,
                    even = index % 2 == 0,
                    nearEnd = index >= visible.size - 4,
                    controller = controller,
                    activeState = activeState,
                    videosState = videosState,
                    onOpen = onOpen,
                    onPlay = onPlay,
                    onRename = onRename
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
}

@Composable
private fun TableHeader() {
    val c = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        HeaderCell("Title", W_TITLE, TextAlign.Start, c)
        HeaderCell("MAL/MDL", W_MDL, TextAlign.Center, c)
        HeaderCell("DDL", W_DDL, TextAlign.Center, c)
        HeaderCell("Download", W_DOWNLOAD, TextAlign.Center, c)
        HeaderCell("Watch", W_WATCH, TextAlign.Center, c)
    }
}

@Composable
private fun RowScope.HeaderCell(text: String, weight: Float, align: TextAlign, color: Color) {
    Text(
        text = text.uppercase(),
        modifier = Modifier.weight(weight),
        textAlign = align,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp
    )
}

/** One release: the normal table row, or (for multi-file releases) a row that expands. */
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
    onRename: (List<DownloadedVideo>) -> Unit
) {
    val colors = rowColors(even)
    val info = remember(item.id) { TitleParser.parse(item.title, item.uploader) }
    val onTag = remember(controller) { { tag: String -> controller.toggleTag(tag) } }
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
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bg, RoundedCornerShape(18.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TitleCell(Modifier.weight(W_TITLE), item, info, colors, onOpen, onTag)
            MalMdlCell(Modifier.weight(W_MDL), info, colors, onOpen)

            if (lookup is GofileLookup.Multi) {
                // Several files: the DDL / Download / Watch cells become one "Click to expand" cell.
                ExpandCell(
                    modifier = Modifier.weight(W_DDL + W_DOWNLOAD + W_WATCH),
                    count = lookup.files.size,
                    expanded = expanded,
                    colors = colors,
                    onClick = { expanded = !expanded }
                )
            } else {
                GofileCell(Modifier.weight(W_DDL), lookup, colors, onOpen) { controller.ensureLookup(item) }
                DownloadCell(
                    modifier = Modifier.weight(W_DOWNLOAD),
                    urls = (lookup as? GofileLookup.Ready)?.urls,
                    dl = dl,
                    downloaded = mine,
                    colors = colors,
                    onDownload = { urls -> DownloadCenter.start(item.id, item.title, urls) },
                    onRename = { onRename(mine) }
                )
                WatchCell(Modifier.weight(W_WATCH), mine, colors) { onPlay(mine.first().path) }
            }
        }

        if (lookup is GofileLookup.Multi && expanded) {
            Column(
                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                lookup.files.forEach { file ->
                    key(file.id) {
                        SubRow(file, even, controller, activeState, videosState, onOpen, onPlay, onRename)
                    }
                }
            }
        }
    }
}

/** One file of an expanded multi-file release: Title -> DDL -> Download -> Watch. */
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
    // Opposite colour of the box around it: dark on yellow, yellow on dark.
    val colors = rowColors(!parentEven)
    val name = controller.fileNames[file.id] ?: file.name
    val dl by remember(file.id) { derivedStateOf { activeState.value[file.id] } }
    val mine by remember(file.id) {
        derivedStateOf { videosState.value.filter { it.releaseId == file.id }.sortedBy { it.name } }
    }

    LaunchedEffect(file.id) { controller.resolveName(file) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bg, RoundedCornerShape(14.dp))
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name,
            modifier = Modifier
                .weight(W_TITLE + W_MDL)
                .padding(end = 6.dp),
            color = colors.fg,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        LinkCell(Modifier.weight(W_DDL), file.url, colors, onOpen)
        DownloadCell(
            modifier = Modifier.weight(W_DOWNLOAD),
            urls = listOf(file.url),
            dl = dl,
            downloaded = mine,
            colors = colors,
            onDownload = { urls -> DownloadCenter.start(file.id, name, urls) },
            onRename = { onRename(mine) }
        )
        WatchCell(Modifier.weight(W_WATCH), mine, colors) { onPlay(mine.first().path) }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TitleCell(
    modifier: Modifier,
    item: FeedItem,
    info: TitleInfo,
    colors: RowColors,
    onOpen: (String) -> Unit,
    onTag: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val nyaaLink = item.nyaaUrl ?: TitleParser.nyaaSearch(item.title)
    val copyTags = {
        clipboard.setText(AnnotatedString(info.tagLine))
        Toast.makeText(context, "Copied: " + info.tagLine, Toast.LENGTH_SHORT).show()
    }

    Column(modifier = modifier.padding(end = 6.dp)) {
        Text(
            item.title,
            color = colors.fg,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        if (info.tags.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            // Tap a tag to search it. Long-press to copy the whole line, e.g. "#SubsNoJutsu #1080p #x265"
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                info.tags.forEach { tag ->
                    if (tag.kind == TagKind.UPLOADER) {
                        Text(
                            tag.text,
                            color = colors.btnFg,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(colors.btnBg)
                                .combinedClickable(
                                    onClick = { onTag(tag.text) },
                                    onLongClick = { copyTags() }
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    } else {
                        Text(
                            tag.text,
                            color = colors.fg,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .combinedClickable(
                                    onClick = { onTag(tag.text) },
                                    onLongClick = { copyTags() }
                                )
                                .padding(vertical = 2.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            LinkChip("Tosho", colors.fg) { onOpen(item.toshoUrl) }
            Text(
                "Nyaa",
                color = colors.btnFg,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.btnBg)
                    .clickable { onOpen(nyaaLink) }
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            )
            val sizeText = remember(item.size) { TitleParser.formatSize(item.size) }
            if (sizeText.isNotEmpty()) {
                Text(
                    sizeText,
                    color = colors.fg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .border(1.dp, colors.fg.copy(alpha = 0.55f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun MalMdlCell(modifier: Modifier, info: TitleInfo, colors: RowColors, onOpen: (String) -> Unit) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "MAL",
            color = colors.btnFg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(colors.btnBg)
                .clickable { onOpen(info.malUrl) }
                .padding(horizontal = 9.dp, vertical = 5.dp)
        )
        Text(
            "MDL",
            color = colors.fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .border(1.dp, colors.fg.copy(alpha = 0.55f), RoundedCornerShape(50))
                .clickable { onOpen(info.mdlUrl) }
                .padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

/** DDL cell of a normal release (loading / link / none / retry). */
@Composable
private fun GofileCell(
    modifier: Modifier,
    lookup: GofileLookup?,
    colors: RowColors,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when (lookup) {
            is GofileLookup.Ready -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpen(lookup.urls.first()) }
                    .padding(4.dp)
            ) {
                Icon(Icons.Rounded.Link, contentDescription = "Gofile link", tint = colors.fg, modifier = Modifier.size(20.dp))
                Text(
                    if (lookup.urls.size > 1) "Gofile x" + lookup.urls.size else "Gofile",
                    color = colors.fg,
                    fontSize = 9.sp,
                    maxLines = 1
                )
            }
            is GofileLookup.None -> Text("—", color = colors.fg.copy(alpha = 0.6f), fontSize = 16.sp)
            is GofileLookup.Error -> Icon(
                Icons.Rounded.Refresh,
                contentDescription = "Retry",
                tint = colors.fg,
                modifier = Modifier
                    .size(22.dp)
                    .clickable { onRetry() }
            )
            // A static dots label instead of a spinner: spinners animate every frame and
            // many of them on screen at once make scrolling stutter.
            else -> Text("···", color = colors.fg.copy(alpha = 0.6f), fontSize = 16.sp)
        }
    }
}

/** DDL cell of one file inside an expanded multi-file release. */
@Composable
private fun LinkCell(modifier: Modifier, url: String, colors: RowColors, onOpen: (String) -> Unit) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { onOpen(url) }
                .padding(4.dp)
        ) {
            Icon(Icons.Rounded.Link, contentDescription = "Gofile link", tint = colors.fg, modifier = Modifier.size(20.dp))
            Text("Gofile", color = colors.fg, fontSize = 9.sp, maxLines = 1)
        }
    }
}

@Composable
private fun ExpandCell(
    modifier: Modifier,
    count: Int,
    expanded: Boolean,
    colors: RowColors,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(colors.btnBg)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (expanded) "Hide files" else "Click to expand",
                color = colors.btnFg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.btnFg,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(count.toString() + " files", color = colors.fg, fontSize = 10.sp)
    }
}

/** Download button -> progress -> "Downloaded" + Rename. [urls] is null until the link is known. */
@Composable
private fun DownloadCell(
    modifier: Modifier,
    urls: List<String>?,
    dl: DlState?,
    downloaded: List<DownloadedVideo>,
    colors: RowColors,
    onDownload: (List<String>) -> Unit,
    onRename: () -> Unit
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        when {
            dl is DlState.Resolving -> {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.fg)
                Text("Preparing…", color = colors.fg, fontSize = 10.sp)
            }
            dl is DlState.Running -> {
                val label = if (dl.parts > 1) {
                    (dl.progress * 100).toInt().toString() + "%  (" + dl.part + "/" + dl.parts + ")"
                } else {
                    (dl.progress * 100).toInt().toString() + "%"
                }
                Text(label, color = colors.fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                LinearProgressIndicator(
                    progress = { dl.progress },
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .height(5.dp)
                        .clip(CircleShape),
                    color = colors.btnBg,
                    trackColor = colors.fg.copy(alpha = 0.2f)
                )
            }
            dl is DlState.Failed -> {
                Pill("Retry", Icons.Rounded.Replay, colors.btnBg, colors.btnFg) {
                    urls?.let(onDownload)
                }
                Text(dl.message, color = colors.fg, fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            downloaded.isNotEmpty() -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.fg, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Downloaded", color = colors.fg, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Pill("Rename", Icons.Rounded.Edit, colors.btnBg, colors.btnFg, onClick = onRename)
            }
            urls != null -> Pill("Download", Icons.Rounded.Download, colors.btnBg, colors.btnFg) {
                onDownload(urls)
            }
            else -> Pill("Download", Icons.Rounded.Download, colors.btnBg, colors.btnFg, enabled = false) {}
        }
    }
}

@Composable
private fun WatchCell(modifier: Modifier, downloaded: List<DownloadedVideo>, colors: RowColors, onWatch: () -> Unit) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val canWatch = downloaded.isNotEmpty()
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (canWatch) colors.btnBg else colors.btnBg.copy(alpha = 0.25f))
                .clickable(enabled = canWatch, onClick = onWatch),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = "Watch",
                tint = if (canWatch) colors.btnFg else colors.btnFg.copy(alpha = 0.4f)
            )
        }
    }
}

@Composable
private fun LinkChip(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
private fun Pill(
    text: String,
    icon: ImageVector,
    bg: Color,
    fg: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (enabled) bg else bg.copy(alpha = 0.25f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) fg else fg.copy(alpha = 0.4f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text,
            color = if (enabled) fg else fg.copy(alpha = 0.4f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun RenameDialog(files: List<DownloadedVideo>, onDismiss: () -> Unit) {
    val names = remember { files.map { mutableStateOf(File(it.path).name) } }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Rename file" + if (files.size > 1) "s" else "") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                files.forEachIndexed { i, _ ->
                    OutlinedTextField(
                        value = names[i].value,
                        onValueChange = { names[i].value = it },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                var firstError: String? = null
                files.forEachIndexed { i, f ->
                    if (File(f.path).name != names[i].value) {
                        val e = DownloadCenter.rename(f.path, names[i].value)
                        if (e != null && firstError == null) firstError = e
                    }
                }
                if (firstError == null) onDismiss() else error = firstError
            }) { Text("Save", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    )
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
                            .clip(RoundedCornerShape(50))
                            .background(if (on) primary else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { controller.toggleTag(tag) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
