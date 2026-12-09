package com.tosho.gofilebot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** App-wide switch for the release detail tab: open it with a release page address and title. */
object ReleaseDetail {
    var url by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf("")
        private set

    fun open(pageUrl: String, releaseTitle: String) { title = releaseTitle; url = pageUrl }
    fun close() { url = null }
}

/** Small network helper for the detail tab (pages as text, pictures as bitmaps). */
private object DetailNet {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private const val UA = "Mozilla/5.0 (Android 14; Mobile) ToshoDrops/1.0"
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Page text. Tries the .net and .org address of AnimeTosho. */
    suspend fun page(url: String): String? = withContext(Dispatchers.IO) {
        val candidates = linkedSetOf(url, url.replace("animetosho.net", "animetosho.org"), url.replace("animetosho.org", "animetosho.net"))
        for (u in candidates) {
            try {
                val req = Request.Builder().url(u).header("User-Agent", UA).header("Accept", "text/html").build()
                client.newCall(req).execute().use { r ->
                    if (r.isSuccessful) {
                        val t = r.body?.string()
                        if (!t.isNullOrBlank()) return@withContext t
                    }
                }
            } catch (e: Exception) {
            }
        }
        null
    }

    suspend fun image(url: String): Bitmap? {
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).header("User-Agent", UA)
                    .header("Referer", "https://animetosho.net/").build()
                client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@withContext null
                    val bytes = r.body?.bytes() ?: return@withContext null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 1600) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also { cache.put(url, it) }
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

private sealed class Loaded<out T> {
    object Loading : Loaded<Nothing>()
    object Failed : Loaded<Nothing>()
    data class Done<T>(val value: T) : Loaded<T>()
}

/**
 * Full-screen tab for one release: collapsible file info first, then the screenshots, all read
 * from the AnimeTosho pages inside the app.
 */
@Composable
fun ToshoDetailScreen(pageUrl: String, title: String, onClose: () -> Unit) {
    BackHandler { onClose() }

    var files by remember(pageUrl) { mutableStateOf<Loaded<List<DetailFile>>>(Loaded.Loading) }
    var shots by remember(pageUrl) { mutableStateOf<Loaded<List<Shot>>>(Loaded.Loading) }
    var zoom by remember { mutableStateOf<Shot?>(null) }
    var mal by remember(pageUrl) { mutableStateOf<MalInfo?>(null) }
    val show = remember(title) { Rules.showOf(title) }
    val following = Rules.isFollowing(title)
    LaunchedEffect(show) { mal = MalClient.lookup(show) }

    LaunchedEffect(pageUrl) {
        val html = DetailNet.page(pageUrl)
        if (html == null) {
            files = Loaded.Failed
            shots = Loaded.Failed
        } else {
            files = Loaded.Done(ToshoDetailParser.files(html, pageUrl))
            shots = Loaded.Done(ToshoDetailParser.screenshots(html, pageUrl))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 2
                )
                IconButton(onClick = { InAppBrowser.open(pageUrl) }) { Icon(Icons.Rounded.Language, "Open the page") }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (show.isNotBlank()) item(key = "follow") {
                    Text(
                        if (following) "\u2713 Following " + show else "Follow " + show + " (notify me of new episodes)",
                        color = if (following) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (following) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { if (following) Rules.unfollow(title) else Rules.follow(title) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                mal?.let { m -> item(key = "mal") { MalCard(m) } }
                item { SectionHeader("File info") }
                when (val f = files) {
                    is Loaded.Loading -> item { Busy() }
                    is Loaded.Failed -> item { Note("Could not load the page. Check your connection.") }
                    is Loaded.Done -> {
                        if (f.value.isEmpty()) item { Note("No file pages found for this release.") }
                        items(f.value, key = { it.url }) { file -> FileInfoBar(file) }
                    }
                }

                item { Spacer(Modifier.height(6.dp)); SectionHeader("Screenshots") }
                when (val s = shots) {
                    is Loaded.Loading -> item { Busy() }
                    is Loaded.Failed -> item { Note("Could not load the page. Check your connection.") }
                    is Loaded.Done -> {
                        if (s.value.isEmpty()) item { Note("No screenshots on this release.") }
                        items(s.value, key = { it.full }) { shot -> ShotImage(shot) { zoom = shot } }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }

        zoom?.let { shot ->
            BackHandler { zoom = null }
            Box(
                modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)
                    .clickable { zoom = null },
                contentAlignment = Alignment.Center
            ) {
                var bmp by remember(shot.full) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(shot.full) { bmp = DetailNet.image(shot.full) ?: DetailNet.image(shot.thumb) }
                val b = bmp
                if (b == null) CircularProgressIndicator() else Image(
                    b.asImageBitmap(), "Screenshot",
                    modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(text, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black, fontSize = 15.sp)
}

@Composable
private fun Busy() {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.width(26.dp).height(26.dp), strokeWidth = 3.dp)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
}

/** One file: a bar that expands to show its media info (loaded the first time it opens). */
@Composable
private fun FileInfoBar(file: DetailFile) {
    var open by remember(file.url) { mutableStateOf(false) }
    var info by remember(file.url) { mutableStateOf<Loaded<List<InfoSection>>>(Loaded.Loading) }
    var started by remember(file.url) { mutableStateOf(false) }

    LaunchedEffect(open) {
        if (open && !started) {
            started = true
            val html = DetailNet.page(file.url)
            info = if (html == null) Loaded.Failed else Loaded.Done(ToshoDetailParser.info(html))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (file.size.isNotBlank()) file.name + " (" + file.size + ")" else file.name,
                modifier = Modifier.weight(1f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (open) 4 else 1
            )
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Collapse" else "Expand")
        }
        if (open) {
            Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
                when (val i = info) {
                    is Loaded.Loading -> Busy()
                    is Loaded.Failed -> Note("Could not load the file info.")
                    is Loaded.Done -> {
                        if (i.value.isEmpty()) Note("No media info found on this file page.")
                        i.value.forEach { section ->
                            Text(
                                section.title,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                            )
                            section.rows.forEach { (k, v) ->
                                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    if (k.isNotEmpty()) {
                                        Text(
                                            k,
                                            modifier = Modifier.weight(0.42f).padding(end = 8.dp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 12.sp
                                        )
                                    }
                                    Text(v, modifier = Modifier.weight(0.58f), fontSize = 12.sp)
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
private fun ShotImage(shot: Shot, onClick: () -> Unit) {
    var bmp by remember(shot.full) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(shot.full) { mutableStateOf(false) }
    LaunchedEffect(shot.full) {
        val b = DetailNet.image(shot.full) ?: DetailNet.image(shot.thumb)
        bmp = b
        failed = b == null
    }
    val b = bmp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .then(if (b == null) Modifier.aspectRatio(16f / 9f) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        when {
            b != null -> Image(b.asImageBitmap(), "Screenshot", modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
            failed -> Text("Could not load this picture", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> CircularProgressIndicator(modifier = Modifier.width(26.dp).height(26.dp), strokeWidth = 3.dp)
        }
    }
}

/** Poster, score and synopsis from MyAnimeList; tap the text to read more. */
@Composable
private fun MalCard(m: MalInfo) {
    var poster by remember(m.imageUrl) { mutableStateOf<Bitmap?>(null) }
    var more by remember(m.url) { mutableStateOf(false) }
    LaunchedEffect(m.imageUrl) { if (m.imageUrl.isNotBlank()) poster = DetailNet.image(m.imageUrl) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val p = poster
        Box(
            modifier = Modifier
                .width(84.dp)
                .height(120.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            if (p != null) Image(p.asImageBitmap(), m.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("MyAnimeList", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(m.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2)
            val facts = listOfNotNull(
                m.score?.let { "\u2605 " + it },
                m.episodes?.let { "$it eps" },
                m.status.takeIf { it.isNotBlank() }
            ).joinToString("  \u00b7  ")
            if (facts.isNotEmpty()) Text(facts, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            if (m.synopsis.isNotBlank()) {
                Text(
                    m.synopsis,
                    fontSize = 12.sp,
                    maxLines = if (more) 40 else 4,
                    modifier = Modifier.padding(top = 4.dp).clickable { more = !more }
                )
            }
        }
    }
}
