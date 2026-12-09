package com.tosho.gofilebot

import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Left sidebar > Downloads: everything this app has saved, laid out like the feed but without a
 * download button. Each file can be played from the phone or streamed again from Gofile, and
 * files can be selected and deleted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(controller: FeedController, onPlay: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val videos by DownloadCenter.videos.collectAsState()

    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var confirm by remember { mutableStateOf<Set<String>?>(null) }

    // Files that were deleted elsewhere leave the selection too.
    androidx.compose.runtime.LaunchedEffect(videos) {
        val present = videos.map { it.path }.toSet()
        selected.removeAll { it !in present }
    }

    BackHandler(enabled = selecting) { selecting = false; selected.clear() }

    fun stream(v: DownloadedVideo) {
        scope.launch {
            val base = v.releaseId.substringBefore(':')
            val item = FeedItem(base, v.title, "https://animetosho.net/view/" + base, null, 0L)
            controller.loadLookup(item)
            var tries = 0
            while (controller.lookups[base] is GofileLookup.Loading && tries < 25) {
                delay(300); tries++
            }
            val urls = when (val l = controller.lookups[base]) {
                is GofileLookup.Ready -> l.urls
                is GofileLookup.Multi -> l.files.filter { it.id == v.releaseId }.map { it.url }
                    .ifEmpty { l.files.map { it.url } }
                else -> emptyList()
            }
            if (urls.isEmpty()) Toast.makeText(context, "No stream link found for this release", Toast.LENGTH_SHORT).show()
            else onPlay(urls.first())
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (videos.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Rounded.Download, null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "No downloads yet",
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 16.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Files you download from the feed or the in-app browser show up here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp, textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (selecting) selected.size.toString() + " selected"
                    else videos.size.toString() + (if (videos.size == 1) " file" else " files"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                if (selecting) {
                    val all = selected.size == videos.size
                    TextButton(onClick = {
                        if (all) selected.clear() else { selected.clear(); selected.addAll(videos.map { it.path }) }
                    }) { Text(if (all) "Select none" else "Select all") }
                    TextButton(
                        enabled = selected.isNotEmpty(),
                        onClick = { confirm = selected.toSet() }
                    ) { Text("Delete (" + selected.size + ")", color = if (selected.isNotEmpty()) Color(0xFFFF6B6B) else Color.Gray) }
                    TextButton(onClick = { selecting = false; selected.clear() }) { Text("Done") }
                } else {
                    TextButton(onClick = { selecting = true }) { Text("Select") }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
            ) {
                itemsIndexed(videos, key = { _, v -> v.path }, contentType = { _, _ -> "download" }) { index, v ->
                    val colors = rowColors(index % 2 == 0)
                    val baseId = v.releaseId.substringBefore(':')
                    val isRelease = baseId.isNotEmpty() && baseId.all { it.isDigit() }
                    val uploader = remember(v.title) {
                        Regex("""^\[([^\]]+)\]""").find(v.title)?.groupValues?.get(1) ?: ""
                    }
                    val info = remember(v.title) { TitleParser.parse(v.title, uploader) }
                    val meta = remember(v.savedAt, v.size) {
                        val parts = ArrayList<String>()
                        if (v.size > 0) parts.add(TitleParser.formatSize(v.size))
                        if (v.savedAt > 0) parts.add(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(v.savedAt)))
                        (info.tagLine + if (parts.isNotEmpty()) "  ·  " + parts.joinToString("  ·  ") else "").trim()
                    }
                    val isSelected = v.path in selected

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.bg, CardShape)
                            .tap {
                                if (selecting) {
                                    if (isSelected) selected.remove(v.path) else selected.add(v.path)
                                }
                            }
                            .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.Top) {
                            if (selecting) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { on -> if (on) selected.add(v.path) else selected.remove(v.path) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = colors.btnBg,
                                        checkmarkColor = colors.btnFg,
                                        uncheckedColor = colors.fg
                                    ),
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(Modifier.size(8.dp))
                            }
                            Text(
                                v.title,
                                color = colors.fg,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .then(
                                        if (isRelease && !selecting)
                                            Modifier.tap { ReleaseDetail.open("https://animetosho.net/view/" + baseId, v.title) }
                                        else Modifier
                                    )
                            )
                        }
                        if (v.name.isNotBlank() && v.name != v.title) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                v.name,
                                color = colors.fg.copy(alpha = 0.65f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (meta.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(meta, color = colors.fg.copy(alpha = 0.8f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(12.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FlowRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isRelease) LinkChip("Tosho", colors) { InAppBrowser.open("https://animetosho.net/view/" + baseId) }
                                LinkChip("Nyaa", colors) { InAppBrowser.open(TitleParser.nyaaSearch(v.title)) }
                                LinkChip("MAL", colors) { InAppBrowser.open(info.malUrl) }
                            }
                            Spacer(Modifier.size(8.dp))
                            if (!selecting) {
                                if (isRelease) {
                                    RoundButton(
                                        Icons.Rounded.Cloud, "Stream from Gofile",
                                        Color.Transparent, colors.fg, border = colors.fg.copy(alpha = 0.4f), size = 38.dp
                                    ) { stream(v) }
                                    Spacer(Modifier.size(8.dp))
                                }
                                PlayButton(v.isVideo, colors) { onPlay(v.path) }
                                Spacer(Modifier.size(8.dp))
                                RoundButton(
                                    Icons.Rounded.Delete, "Delete",
                                    Color.Transparent, colors.fg, border = colors.fg.copy(alpha = 0.4f), size = 38.dp
                                ) { confirm = setOf(v.path) }
                            }
                        }
                    }
                }
            }
        }
    }

    confirm?.let { paths ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete " + paths.size + (if (paths.size == 1) " file?" else " files?")) },
            text = { Text("They are removed from your phone. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        val n = DownloadCenter.deleteFiles(paths)
                        selected.clear()
                        selecting = false
                        Toast.makeText(context, "Deleted $n file(s)", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Delete", color = Color(0xFFFF6B6B)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }
        )
    }
}
