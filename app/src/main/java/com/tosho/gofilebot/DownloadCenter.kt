package com.tosho.gofilebot

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.io.File
import java.io.IOException

data class DownloadedVideo(val releaseId: String, val title: String, val path: String) {
    val name: String get() = File(path).name
}

sealed class DlState {
    object Resolving : DlState()
    data class Running(val progress: Float, val part: Int, val parts: Int) : DlState()
    data class Failed(val message: String) : DlState()
}

/** App-wide downloads: lives outside the UI so switching pages never stops a download. */
object DownloadCenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gofile = GofileClient()
    private val saveLock = Mutex()

    private val _active = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val active: StateFlow<Map<String, DlState>> = _active.asStateFlow()

    private val _videos = MutableStateFlow<List<DownloadedVideo>>(emptyList())
    val videos: StateFlow<List<DownloadedVideo>> = _videos.asStateFlow()

    private var store: DataStoreManager? = null
    private var folder: File? = null
    private var appContext: Context? = null

    private val videoExtensions = setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "flv")

    fun init(context: Context) {
        if (store != null) return
        val app = context.applicationContext
        appContext = app
        val ds = DataStoreManager(app)
        store = ds
        val base = app.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: app.filesDir
        folder = File(base, "ToshoDrops").also { it.mkdirs() }

        scope.launch {
            val loaded = ds.loadDownloads().mapNotNull { decode(it) }.filter { File(it.path).exists() }
            _videos.update { current -> current + loaded.filter { l -> current.none { it.path == l.path } } }
            persist()
        }
    }

    fun start(releaseId: String, title: String, gofileUrls: List<String>) {
        val dir = folder ?: return
        val current = _active.value[releaseId]
        if (current != null && current !is DlState.Failed) return
        if (_videos.value.any { it.releaseId == releaseId }) return

        setState(releaseId, DlState.Resolving)
        startService()
        scope.launch {
            try {
                val all = ArrayList<GofileFile>()
                for (url in gofileUrls) all.addAll(gofile.listFiles(url))
                val videos = all.filter { File(it.name).extension.lowercase() in videoExtensions }
                val chosen = if (videos.isNotEmpty()) videos else all
                if (chosen.isEmpty()) throw IOException("No files found on Gofile")

                val totalSize = chosen.sumOf { it.size }.coerceAtLeast(1L)
                val token = gofile.token()
                var finishedBytes = 0L

                chosen.forEachIndexed { index, file ->
                    val target = uniqueFile(dir, safeName(file.name))
                    val partial = File(dir, target.name + ".part")
                    val doneBefore = finishedBytes
                    // Network hiccups: retry and resume from the partial file.
                    var attempt = 0
                    while (true) {
                        try {
                            gofile.download(file, partial, token) { bytes ->
                                val p = ((doneBefore + bytes).toFloat() / totalSize).coerceIn(0f, 1f)
                                setState(releaseId, DlState.Running(p, index + 1, chosen.size))
                            }
                            break
                        } catch (e: IOException) {
                            attempt++
                            if (attempt >= MAX_RETRIES) throw e
                            delay(3000L * attempt)
                        }
                    }
                    if (!partial.renameTo(target)) throw IOException("Could not save the file")
                    finishedBytes += file.size
                    _videos.update { listOf(DownloadedVideo(releaseId, title, target.absolutePath)) + it }
                    persist()
                }
                clearState(releaseId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState(releaseId, DlState.Failed(e.localizedMessage ?: "Download failed"))
            }
        }
    }

    private val directClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Downloads one plain video link (used by the Donghua page). Resumes from a partial file
     * after a network hiccup and shows progress like every other download.
     */
    fun startDirect(releaseId: String, title: String, url: String, fileName: String) {
        val dir = folder ?: return
        val current = _active.value[releaseId]
        if (current != null && current !is DlState.Failed) return
        if (_videos.value.any { it.releaseId == releaseId }) return

        setState(releaseId, DlState.Resolving)
        startService()
        scope.launch {
            try {
                val target = uniqueFile(dir, safeName(fileName))
                val partial = File(dir, target.name + ".part")
                var attempt = 0
                while (true) {
                    try {
                        directFetch(url, partial) { p -> setState(releaseId, DlState.Running(p, 1, 1)) }
                        break
                    } catch (e: IOException) {
                        attempt++
                        if (attempt >= MAX_RETRIES) throw e
                        delay(3000L * attempt)
                    }
                }
                if (!partial.renameTo(target)) throw IOException("Could not save the file")
                _videos.update { listOf(DownloadedVideo(releaseId, title, target.absolutePath)) + it }
                persist()
                clearState(releaseId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState(releaseId, DlState.Failed(e.localizedMessage ?: "Download failed"))
            }
        }
    }

    /** Writes [url] into [partial], continuing from the bytes already there. */
    private fun directFetch(url: String, partial: File, onProgress: (Float) -> Unit) {
        val existing = if (partial.exists()) partial.length() else 0L
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) Chrome/124.0 Mobile Safari/537.36")
            .apply { if (existing > 0) header("Range", "bytes=" + existing + "-") }
            .build()
        directClient.newCall(req).execute().use { resp ->
            if (resp.code == 416) return // the partial file is already complete
            if (!resp.isSuccessful) throw IOException("Download error " + resp.code)
            val body = resp.body ?: throw IOException("Empty response")
            val resumed = resp.code == 206
            val base = if (resumed) existing else 0L
            val total = body.contentLength().let { if (it > 0) it + base else -1L }
            FileOutputStream(partial, resumed).use { out ->
                val buf = ByteArray(64 * 1024)
                var written = base
                var lastTick = 0L
                body.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        val now = System.currentTimeMillis()
                        if (total > 0 && now - lastTick > 250) {
                            lastTick = now
                            onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
                if (total > 0 && written < total) throw IOException("Connection dropped")
            }
        }
    }

    /** Returns an error message, or null when the rename worked. */
    fun rename(oldPath: String, newName: String): String? {
        val old = File(oldPath)
        var clean = safeName(newName.trim())
        if (clean.isBlank()) return "Name can't be empty"
        if (File(clean).extension.isEmpty() && old.extension.isNotEmpty()) {
            clean += "." + old.extension
        }
        val target = File(old.parentFile, clean)
        if (target.absolutePath == old.absolutePath) return null
        if (target.exists()) return "A file with that name already exists"
        if (!old.renameTo(target)) return "Rename failed"

        _videos.update { list ->
            list.map { if (it.path == oldPath) it.copy(path = target.absolutePath) else it }
        }
        persist()
        return null
    }

    /** Keeps the process alive (foreground service + notification) while downloads run. */
    private fun startService() {
        val ctx = appContext ?: return
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
        } catch (e: Exception) {
            // Downloads still run; they just are not protected from being killed.
        }
    }

    private const val MAX_RETRIES = 6

    private fun setState(id: String, state: DlState) {
        _active.update { it + (id to state) }
    }

    private fun clearState(id: String) {
        _active.update { it - id }
    }

    private fun persist() {
        val ds = store ?: return
        scope.launch {
            saveLock.withLock { ds.saveDownloads(_videos.value.map { encode(it) }) }
        }
    }

    private fun encode(v: DownloadedVideo) = v.releaseId + "\t" + v.path + "\t" + v.title

    private fun decode(line: String): DownloadedVideo? {
        val parts = line.split("\t", limit = 3)
        if (parts.size < 3) return null
        return DownloadedVideo(parts[0], parts[2], parts[1])
    }

    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = f.nameWithoutExtension
        val ext = f.extension
        var n = 1
        while (f.exists()) {
            f = File(dir, base + " (" + n + ")" + if (ext.isNotEmpty()) "." + ext else "")
            n++
        }
        return f
    }
}
