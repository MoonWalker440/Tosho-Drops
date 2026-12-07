package com.tosho.gofilebot

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** "Soul Land 2 Episode 182" -> show "Soul Land 2", badge "EP 182". Extra words (e.g. "PV") join the badge. */
private data class EpisodeTitle(val show: String, val badge: String?)

private val EPISODE = Regex("""(?i)^(.*?)\s*\bEpisode\s*(\d+(?:\.\d+)?)\s*(.*)$""")

private fun splitTitle(title: String): EpisodeTitle {
    val m = EPISODE.find(title) ?: return EpisodeTitle(title, null)
    val show = m.groupValues[1].trim(' ', '-', ':')
    if (show.isEmpty()) return EpisodeTitle(title, null)
    val extra = m.groupValues[3].trim()
    return EpisodeTitle(show, "EP " + m.groupValues[2] + if (extra.isNotEmpty()) " · $extra" else "")
}

/** Donghua: the newest episodes from animexin.dev, as cards like the AnimeTosho feed. */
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

    LazyColumn(
        state = controller.listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        itemsIndexed(
            controller.items,
            key = { _, ep -> ep.id },
            contentType = { _, _ -> "episode" }
        ) { index, ep ->
            DonghuaCard(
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

    renameFiles?.let { files ->
        RenameDialog(files = files, onDismiss = { renameFiles = null })
    }
}

/**
 * One episode card:
 *   Show name                      (stream) (download)
 *   [EP 182] [1080p]
 */
@Composable
private fun DonghuaCard(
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
    val context = LocalContext.current
    val key = "dh:" + ep.id
    val title = remember(ep.id) { splitTitle(ep.title) }
    val firstTime = remember(ep.id) { controller.firstShow(ep.id) }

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
    val fullTitle = if (ready != null && ready.quality.isNotEmpty()) ep.title + " (" + ready.quality + ")" else ep.title

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .appear(firstTime)
            .background(colors.bg, CardShape)
            .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                title.show,
                color = colors.fg,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title.badge ?: "Episode",
                    color = colors.btnFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    modifier = Modifier
                        .background(colors.btnBg, RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                )
                AnimatedVisibility(
                    visible = ready != null && ready.quality.isNotEmpty(),
                    enter = expandHorizontally() + fadeIn() + scaleIn(initialScale = 0.6f),
                    exit = fadeOut()
                ) {
                    Row {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            ready?.quality ?: "",
                            color = colors.fg.copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .background(colors.fg.copy(alpha = 0.08f), RoundedCornerShape(50))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // Stream (plays the downloaded copy when there is one)
        val canPlay = ready != null || mine.isNotEmpty()
        AnimatedContent(
            targetState = when {
                canPlay -> 1
                lookup is DonghuaLookup.Failed -> 2
                else -> 0
            },
            transitionSpec = {
                (fadeIn(tween(220)) + scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.5f)) togetherWith
                    fadeOut(tween(120))
            },
            contentAlignment = Alignment.Center,
            label = "stream"
        ) { state ->
            when (state) {
                1 -> RoundButton(Icons.Rounded.PlayArrow, "Stream", colors.btnBg, colors.btnFg) {
                    if (mine.isNotEmpty()) onPlayLocal(mine.first().path)
                    else ready?.let { onStream(it.url, fullTitle) }
                }
                2 -> RoundButton(
                    Icons.Rounded.Refresh,
                    "Retry",
                    Color.Transparent,
                    colors.fg,
                    border = colors.fg.copy(alpha = 0.5f),
                    onLongClick = {
                        (lookup as? DonghuaLookup.Failed)?.let {
                            Toast.makeText(context, it.message, Toast.LENGTH_LONG).show()
                        }
                    }
                ) { controller.retry(ep) }
                else -> PendingCircle(colors)
            }
        }
        Spacer(Modifier.width(8.dp))
        DownloadButton(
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
