package com.tosho.gofilebot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val W_TITLE_D = 0.46f
private const val W_STREAM_D = 0.22f
private const val W_DOWNLOAD_D = 0.32f

/**
 * Donghua: the newest episodes from animexin.dev, shown like the AnimeTosho feed.
 * Row = Title (quality) -> Stream -> Download.
 */
@Composable
fun DonghuaScreen(
    controller: DonghuaController,
    onPlayLocal: (String) -> Unit,
    onStream: (url: String, title: String) -> Unit
) {
    val activeState = DownloadCenter.active.collectAsState()
    val videosState = DownloadCenter.videos.collectAsState()
    var renameFiles by remember { mutableStateOf<List<DownloadedVideo>?>(null) }
    val onRename = remember { { files: List<DownloadedVideo> -> renameFiles = files } }

    LaunchedEffect(Unit) {
        if (controller.items.isEmpty()) controller.loadMore()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        val c = MaterialTheme.colorScheme.primary
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            DHeader("Title", W_TITLE_D, TextAlign.Start, c)
            DHeader("Stream", W_STREAM_D, TextAlign.Center, c)
            DHeader("Download", W_DOWNLOAD_D, TextAlign.Center, c)
        }
        Spacer(Modifier.height(8.dp))

        LazyColumn(
            state = controller.listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            itemsIndexed(
                controller.items,
                key = { _, ep -> ep.id },
                contentType = { _, _ -> "episode" }
            ) { index, ep ->
                DonghuaRow(
                    ep = ep,
                    even = index % 2 == 0,
                    nearEnd = index >= controller.items.size - 4,
                    controller = controller,
                    activeState = activeState,
                    videosState = videosState,
                    onPlayLocal = onPlayLocal,
                    onStream = onStream,
                    onRename = onRename
                )
            }
            item(contentType = "footer") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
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
                            "That's everything for now",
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
private fun RowScope.DHeader(text: String, weight: Float, align: TextAlign, color: androidx.compose.ui.graphics.Color) {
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

@Composable
private fun DonghuaRow(
    ep: DonghuaEpisode,
    even: Boolean,
    nearEnd: Boolean,
    controller: DonghuaController,
    activeState: State<Map<String, DlState>>,
    videosState: State<List<DownloadedVideo>>,
    onPlayLocal: (String) -> Unit,
    onStream: (String, String) -> Unit,
    onRename: (List<DownloadedVideo>) -> Unit
) {
    val colors = rowColors(even)
    val key = "dh:" + ep.id

    // Wait a moment before touching the network, so rows flung past during a scroll cost nothing.
    LaunchedEffect(ep.id) {
        delay(250)
        controller.lookup(ep)
    }
    LaunchedEffect(ep.id, nearEnd) {
        if (nearEnd) controller.loadMore()
    }

    val lookup = controller.lookups[ep.id]
    val ready = (lookup as? DonghuaLookup.Ready)?.stream
    val dl by remember(key) { derivedStateOf { activeState.value[key] } }
    val mine by remember(key) {
        derivedStateOf { videosState.value.filter { it.releaseId == key }.sortedBy { it.name } }
    }
    val title = if (ready != null && ready.quality.isNotEmpty()) ep.title + " (" + ready.quality + ")" else ep.title

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bg, RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            modifier = Modifier.weight(W_TITLE_D).padding(end = 6.dp),
            color = colors.fg,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )

        // ---- Stream (plays the downloaded copy when there is one)
        Box(modifier = Modifier.weight(W_STREAM_D), contentAlignment = Alignment.Center) {
            when {
                ready != null || mine.isNotEmpty() -> Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.btnBg)
                        .tap {
                            if (mine.isNotEmpty()) onPlayLocal(mine.first().path)
                            else ready?.let { onStream(it.url, title) }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Stream", tint = colors.btnFg)
                }
                lookup is DonghuaLookup.Failed -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).tap { controller.retry(ep) }.padding(4.dp)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Retry", tint = colors.fg, modifier = Modifier.size(20.dp))
                    Text(
                        lookup.message,
                        color = colors.fg,
                        fontSize = 8.sp,
                        lineHeight = 10.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
                else -> Text("···", color = colors.fg.copy(alpha = 0.6f), fontSize = 16.sp)
            }
        }

        // ---- Download (+ Rename once finished)
        DownloadCell(
            modifier = Modifier.weight(W_DOWNLOAD_D),
            urls = ready?.let { listOf(it.url) },
            dl = dl,
            downloaded = mine,
            colors = colors,
            onDownload = {
                ready?.let { DownloadCenter.startDirect(key, ep.title, it.url, it.fileName) }
            },
            onRename = { onRename(mine) }
        )
    }
}
