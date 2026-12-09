package com.tosho.gofilebot

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

/** An address other apps can read, for sharing or "open with". */
private fun shareUri(context: android.content.Context, path: String): Uri =
    if (Storage.isContent(path)) Uri.parse(path)
    else FileProvider.getUriForFile(context, context.packageName + ".files", File(path))

/**
 * Left sidebar > Downloads: downloads in progress (pause / cancel) and everything this app has
 * saved, laid out like the feed but without a download button. Files can be searched, sorted,
 * played, streamed, shared, renamed, moved and deleted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(controller: FeedController, onPlay: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val videos by DownloadCenter.videos.collectAsState()
    val active by DownloadCenter.active.collectAsState()
    val paused by DownloadCenter.paused.collectAsState()

    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var confirm by remember { mutableStateOf<Set<String>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("date") }
    var renameFile by remember { mutableStateOf<DownloadedVideo?>(null) }
    var moveFile by remember { mutableStateOf<DownloadedVideo?>(null) }

    LaunchedEffect(videos) {
        val present = videos.map { it.path }.toSet()
        selected.removeAll { it !in present }
    }
    BackHandler(enabled = selecting) { selecting = false; selected.clear() }

    val mover = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val file = moveFile
        moveFile = null
        if (uri != null && file != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
            }
            Toast.makeText(context, "Moving...", Toast.LENGTH_SHORT).show()
            scope.launch {
                val err = DownloadCenter.moveTo(file.path, uri.toString())
                Toast.makeText(context, err ?: "Moved", Toast.LENGTH_SHORT).show()
            }
        }
    }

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

    // Search words must all appear in the title or file name; then sort.
    val shown = remember(videos, query, sort) {
        val words = query.lowercase().split(' ', ',').filter { it.isNotBlank() }
        val filtered = if (words.isEmpty()) videos else videos.filter { v ->
            val text = (v.title + " " + v.name).lowercase()
            words.all { text.contains(it) }
        }
        when (sort) {
            "size" -> filtered.sortedByDescending { it.size }
            "ripper" -> filtered.sortedWith(
                compareBy<DownloadedVideo> { (TitleParser.groupOf(it.title) ?: "~").lowercase() }.thenByDescending { it.savedAt }
            )
            else -> filtered.sortedByDescending { it.savedAt }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (videos.isEmpty() && active.isEmpty() && paused.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Download, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("No downloads yet", color = MaterialTheme.colorScheme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Files you download from the feed or the in-app browser show up here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            if (videos.isNotEmpty()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search downloads", fontSize = 14.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (selecting) selected.size.toString() + " selected" else shown.size.toString() + " files",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                        )
                        if (!selecting) listOf("date" to "Date", "size" to "Size", "ripper" to "Ripper").forEach { (k, label) ->
                            val on = sort == k
                            Text(
                                label,
                                color = if (on) Color.Black else MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                        RoundedCornerShape(50)
                                    )
                                    .clickable { sort = k }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                    if (selecting) {
                        val all = shown.isNotEmpty() && shown.all { it.path in selected }
                        TextButton(onClick = {
                            if (all) selected.clear() else { selected.clear(); selected.addAll(shown.map { it.path }) }
                        }) { Text(if (all) "None" else "All") }
                        TextButton(enabled = selected.isNotEmpty(), onClick = { confirm = selected.toSet() }) {
                            Text("Delete (" + selected.size + ")", color = if (selected.isNotEmpty()) Color(0xFFFF6B6B) else Color.Gray)
                        }
                        TextButton(onClick = { selecting = false; selected.clear() }) { Text("Done") }
                    } else {
                        TextButton(onClick = { selecting = true }) { Text("Select") }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
            ) {
                // ---- running and paused downloads
                items(active.keys.toList(), key = { "a-" + it }, contentType = { "active" }) { id ->
                    val state = active[id]
                    val progress = (state as? DlState.Running)?.progress
                    ActiveRow(
                        title = DownloadCenter.titleOf(id),
                        status = when {
                            progress != null -> "Downloading " + (progress * 100).toInt() + "%"
                            else -> "Preparing..."
                        },
                        progress = progress,
                        primaryIcon = Icons.Rounded.Pause, primaryLabel = "Pause",
                        onPrimary = { DownloadCenter.pause(id) },
                        secondaryIcon = Icons.Rounded.Close, secondaryLabel = "Cancel",
                        onSecondary = { DownloadCenter.cancel(id) }
                    )
                }
                items(paused.values.toList().filter { it.id !in active }, key = { "p-" + it.id }, contentType = { "paused" }) { p ->
                    ActiveRow(
                        title = p.title,
                        status = "Paused",
                        progress = null,
                        primaryIcon = Icons.Rounded.PlayArrow, primaryLabel = "Resume",
                        onPrimary = { DownloadCenter.resume(p.id) },
                        secondaryIcon = Icons.Rounded.Delete, secondaryLabel = "Discard",
                        onSecondary = { DownloadCenter.discardPaused(p.id) }
                    )
                }

                // ---- saved files
                itemsIndexed(shown, key = { _, v -> v.path }, contentType = { _, _ -> "download" }) { index, v ->
                    val colors = rowColors(index % 2 == 0)
                    val baseId = v.releaseId.substringBefore(':')
                    val isRelease = baseId.isNotEmpty() && baseId.all { it.isDigit() }
                    val uploader = remember(v.title) { TitleParser.groupOf(v.title) ?: "" }
                    val info = remember(v.title) { TitleParser.parse(v.title, uploader) }
                    val meta = remember(v.savedAt, v.size) {
                        val parts = ArrayList<String>()
                        if (v.size > 0) parts.add(TitleParser.formatSize(v.size))
                        if (v.savedAt > 0) parts.add(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(v.savedAt)))
                        (info.tagLine + if (parts.isNotEmpty()) "  ·  " + parts.joinToString("  ·  ") else "").trim()
                    }
                    val isSelected = v.path in selected
                    val watched = PlaybackStore.isWatched(v.name)
                    var menu by remember { mutableStateOf(false) }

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
                                        checkedColor = colors.btnBg, checkmarkColor = colors.btnFg, uncheckedColor = colors.fg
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
                            if (!selecting) Box {
                                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.MoreVert, "More", tint = colors.fg)
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Share") }, onClick = {
                                        menu = false
                                        try {
                                            val send = Intent(Intent.ACTION_SEND)
                                                .setType(Storage.mimeOf(v.name))
                                                .putExtra(Intent.EXTRA_STREAM, shareUri(context, v.path))
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            context.startActivity(Intent.createChooser(send, "Share"))
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Can't share this file", Toast.LENGTH_SHORT).show()
                                        }
                                    })
                                    DropdownMenuItem(text = { Text("Open with...") }, onClick = {
                                        menu = false
                                        try {
                                            val view = Intent(Intent.ACTION_VIEW)
                                                .setDataAndType(shareUri(context, v.path), Storage.mimeOf(v.name))
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            context.startActivity(Intent.createChooser(view, "Open with"))
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show()
                                        }
                                    })
                                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renameFile = v })
                                    DropdownMenuItem(text = { Text("Move to folder...") }, onClick = {
                                        menu = false
                                        moveFile = v
                                        mover.launch(null)
                                    })
                                    DropdownMenuItem(
                                        text = { Text("Delete", color = Color(0xFFFF6B6B)) },
                                        onClick = { menu = false; confirm = setOf(v.path) }
                                    )
                                }
                            }
                        }
                        if (v.name.isNotBlank() && v.name != v.title) {
                            Spacer(Modifier.height(4.dp))
                            Text(v.name, color = colors.fg.copy(alpha = 0.65f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (meta.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(meta, color = colors.fg.copy(alpha = 0.8f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (watched) {
                            Spacer(Modifier.height(4.dp))
                            Text("✓ Watched", color = colors.fg.copy(alpha = 0.75f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                            }
                        }
                    }
                }
            }
        }
    }

    renameFile?.let { f -> RenameDialog(files = listOf(f), onDismiss = { renameFile = null }) }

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

/** A download that is running or paused, with two buttons (pause/resume and cancel/discard). */
@Composable
private fun ActiveRow(
    title: String,
    status: String,
    progress: Float?,
    primaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
    secondaryLabel: String,
    onSecondary: () -> Unit
) {
    val fg = MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, CardShape)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(status, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
            if (progress != null) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }
        Spacer(Modifier.size(8.dp))
        RoundButton(primaryIcon, primaryLabel, Color.Transparent, fg, border = fg.copy(alpha = 0.4f), size = 38.dp) { onPrimary() }
        Spacer(Modifier.size(8.dp))
        RoundButton(secondaryIcon, secondaryLabel, Color.Transparent, fg, border = fg.copy(alpha = 0.4f), size = 38.dp) { onSecondary() }
    }
}
