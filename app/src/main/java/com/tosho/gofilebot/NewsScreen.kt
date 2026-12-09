package com.tosho.gofilebot

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.util.LruCache
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Small picture loader for the news tab. */
private object NewsImages {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    suspend fun load(url: String, maxWidth: Int = 1400): Bitmap? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android 14; Mobile)").build()
                client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@withContext null
                    val bytes = r.body?.bytes() ?: return@withContext null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > maxWidth) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also { cache.put(url, it) }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

@Composable
private fun NetImage(url: String, modifier: Modifier, fit: ContentScale = ContentScale.Crop, maxWidth: Int = 1400) {
    var bmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) { bmp = NewsImages.load(url, maxWidth) }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, modifier = modifier, contentScale = fit)
    else Box(modifier.background(MaterialTheme.colorScheme.surface))
}

/** Left sidebar > Anime News: full X posts (text, pictures, video) from the accounts you add. */
@Composable
fun NewsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var sources by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        NewsStore.init(context.applicationContext)
        val stale = System.currentTimeMillis() - NewsStore.lastLoaded > 10 * 60 * 1000L
        if (NewsStore.posts.isEmpty() || stale) NewsStore.refresh(context.applicationContext)
    }

    val shown = NewsStore.posts.filter { filter == null || it.handle.equals(filter, true) }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (NewsStore.handles.size > 1) Chip("All", filter == null) { filter = null }
                NewsStore.handles.forEach { h ->
                    Chip("@$h", filter.equals(h, true) || (NewsStore.handles.size == 1)) {
                        filter = if (filter.equals(h, true)) null else h
                    }
                }
            }
            IconButton(onClick = { adding = true }) { Icon(Icons.Rounded.Add, "Add account") }
            IconButton(onClick = { sources = true }) { Icon(Icons.Rounded.Tune, "Sources") }
            IconButton(onClick = { scope.launch { NewsStore.refresh(context.applicationContext) } }) {
                Icon(Icons.Rounded.Refresh, "Refresh")
            }
        }
        if (NewsStore.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (NewsStore.status.isNotEmpty()) {
            Text(
                NewsStore.status,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)
        ) {
            items(shown, key = { it.id }, contentType = { "post" }) { p ->
                PostCard(p, onImage = { viewer = it })
            }
        }
    }

    if (adding) AddAccountDialog(
        onDismiss = { adding = false },
        onAdd = { raw ->
            adding = false
            if (NewsStore.addHandle(context.applicationContext, raw)) {
                scope.launch { NewsStore.refresh(context.applicationContext) }
            } else Toast.makeText(context, "Already added or not a valid name", Toast.LENGTH_SHORT).show()
        }
    )
    if (sources) SourcesDialog(onDismiss = { sources = false })
    viewer?.let { url ->
        Dialog(onDismissRequest = { viewer = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { viewer = null }, contentAlignment = Alignment.Center) {
                NetImage(url.replace("name=large", "name=orig"), Modifier.fillMaxSize(), ContentScale.Fit, 2400)
            }
        }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (on) Color.Black else MaterialTheme.colorScheme.onSurface,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun PostCard(p: NewsPost, onImage: (String) -> Unit) {
    val context = LocalContext.current
    val fg = MaterialTheme.colorScheme.onSurface
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, CardShape)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (p.avatar.isNotBlank()) NetImage(p.avatar, Modifier.size(40.dp).clip(CircleShape), maxWidth = 200)
            else Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, color = fg, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val whenText = if (p.time > 0) DateUtils.getRelativeTimeSpanString(
                    p.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                ).toString() else ""
                Text(
                    "@" + p.handle + (if (whenText.isNotEmpty()) "  ·  $whenText" else ""),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1
                )
            }
        }
        if (p.text.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            LinkedText(p.text, fg)
        }
        if (p.images.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p.images.size == 1) {
                    NetImage(p.images[0], Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onImage(p.images[0]) }.aspectRatio(16f / 10f))
                } else {
                    p.images.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            pair.forEach { u ->
                                NetImage(u, Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable { onImage(u) })
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        if (p.videoUrl != null) {
            Spacer(Modifier.height(10.dp))
            NewsVideo(p)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ActionText("Open on X", fg) { InAppBrowser.open(p.url) }
            ActionText("Share", fg) {
                try {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, p.text + "\n" + p.url)
                    context.startActivity(Intent.createChooser(send, "Share"))
                } catch (e: Exception) {
                }
            }
        }
    }
}

@Composable
private fun ActionText(text: String, fg: Color, onClick: () -> Unit) {
    Text(text, color = fg.copy(alpha = 0.7f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onClick))
}

/** Post text with web links you can tap (they open in the in-app browser). */
@Composable
private fun LinkedText(text: String, color: Color) {
    val link = MaterialTheme.colorScheme.primary
    val annotated = remember(text, link) {
        buildAnnotatedString {
            var last = 0
            for (m in Regex("(https?://\\S+)|([#@][\\p{L}\\p{N}_]+)").findAll(text)) {
                append(text.substring(last, m.range.first))
                val isUrl = m.groupValues[1].isNotEmpty()
                val shown = if (isUrl) m.value.trimEnd('.', ',', ')') else m.value
                if (isUrl) pushStringAnnotation("url", shown)
                withStyle(SpanStyle(color = link, textDecoration = if (isUrl) TextDecoration.Underline else null)) { append(shown) }
                if (isUrl) pop()
                if (isUrl && shown.length < m.value.length) append(m.value.substring(shown.length))
                last = m.range.last + 1
            }
            append(text.substring(last))
        }
    }
    ClickableText(
        text = annotated,
        style = TextStyle(color = color, fontSize = 14.sp, lineHeight = 20.sp),
        onClick = { off ->
            annotated.getStringAnnotations("url", off, off).firstOrNull()?.let { InAppBrowser.open(it.item) }
        }
    )
}

/** A video inside the post: shows its picture first, plays inline when tapped. */
@OptIn(UnstableApi::class)
@Composable
private fun NewsVideo(p: NewsPost) {
    val url = p.videoUrl ?: return
    val context = LocalContext.current
    var playing by remember(url) { mutableStateOf(false) }
    val box = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Color.Black)

    if (!playing) {
        Box(box.clickable {
            // Only plain MP4 files play inline; anything else opens on the web page.
            if (url.contains(".m3u8") || url.contains("/hls/")) InAppBrowser.open(p.url) else playing = true
        }, contentAlignment = Alignment.Center) {
            if (!p.videoPoster.isNullOrBlank()) NetImage(p.videoPoster, Modifier.fillMaxSize(), ContentScale.Crop)
            Box(Modifier.size(56.dp).background(Color(0xAA000000), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }
    } else {
        val player = remember(url) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                playWhenReady = true
            }
        }
        DisposableEffect(player) { onDispose { player.release() } }
        AndroidView(
            modifier = box,
            factory = { ctx -> PlayerView(ctx).apply { this.player = player; useController = true } }
        )
    }
}

@Composable
private fun AddAccountDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add an X account") },
        text = {
            Column {
                Text("Paste the account's link or @name. Only public accounts work.", fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    placeholder = { Text("https://x.com/animetv_jp") }
                )
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onAdd(text) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SourcesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var mirror by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sources") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Accounts", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                if (NewsStore.handles.isEmpty()) Text("None yet.", fontSize = 12.sp)
                NewsStore.handles.toList().forEach { h ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("@$h", modifier = Modifier.weight(1f), fontSize = 13.sp)
                        IconButton(onClick = { NewsStore.removeHandle(context, h) }) { Icon(Icons.Rounded.Close, "Remove") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Your own Nitter mirrors (tried first)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                    "X's own public timeline is tried first, then these, then the built-in mirrors. " +
                        "Mirrors come and go, so add one that works for you.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                NewsStore.extraInstances.toList().forEach { u ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(u, modifier = Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { NewsStore.removeInstance(context, u) }) { Icon(Icons.Rounded.Close, "Remove") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = mirror, onValueChange = { mirror = it }, singleLine = true,
                        placeholder = { Text("nitter.example.com", fontSize = 12.sp) },
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        if (NewsStore.addInstance(context, mirror)) mirror = ""
                    }) { Icon(Icons.Rounded.Add, "Add mirror") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}
