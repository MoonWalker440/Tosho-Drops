package com.tosho.gofilebot

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import android.os.Environment
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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

/**
 * [path] is a file path or a content:// address. [fileName] is the saved file's name (cached so lists
 * never query Android while scrolling). Streams use a "stream:" release id and an http path.
 */
data class DownloadedVideo(
    val releaseId: String,
    val title: String,
    val path: String,
    val savedAt: Long = 0L,
    val fileName: String = "",
    val size: Long = 0L
) {
    val name: String
        get() = when {
            fileName.isNotBlank() -> fileName
            path.startsWith("http", ignoreCase = true) -> title
            Storage.isContent(path) -> title
            else -> File(path).name
        }
    val isVideo: Boolean get() = Storage.isVideoName(name)
}

sealed class DlState {
    object Resolving : DlState()
    data class Running(val progress: Float, val part: Int, val parts: Int) : DlState()
}

/** A download that could not be done in the app: [url] is the Gofile page to open instead. */
data class DownloadFailure(val message: String, val url: String)

/** App-wide downloads: lives outside the UI so switching pages never stops a download. */
object DownloadCenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gofile = GofileClient.shared
    private val saveLock = Mutex()

    private val _active = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val active: StateFlow<Map<String, DlState>> = _active.asStateFlow()

    private val _failures = MutableSharedFlow<DownloadFailure>(extraBufferCapacity = 8)
    val failures: SharedFlow<DownloadFailure> = _failures.asSharedFlow()

    private val _videos = MutableStateFlow<List<DownloadedVideo>>(emptyList())
    val videos: StateFlow<List<DownloadedVideo>> = _videos.asStateFlow()

    private var store: DataStoreManager? = null
    private var folder: File? = null
    private var incoming: File? = null
    private var loadJob: Job? = null
    private val jobs = HashMap<String, Job>()

    /** Stops one download (and throws its unfinished temp file away). */
    fun cancel(id: String) {
        synchronized(jobs) { jobs[id] }?.cancel()
    }

    /** Stops every running download. */
    fun cancelAll() {
        synchronized(jobs) { jobs.values.toList() }.forEach { it.cancel() }
    }

    private fun track(id: String, job: Job) {
        synchronized(jobs) { jobs[id] = job }
        job.invokeOnCompletion { synchronized(jobs) { if (jobs[id] === job) jobs.remove(id) } }
    }

    private fun dropPartials(prefix: String) {
        try {
            incoming?.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
        } catch (e: Exception) {
        }
    }

    /** Deletes saved files from the phone and from the list. Returns how many were removed. */
    suspend fun deleteFiles(paths: Set<String>): Int {
        val app = appContext ?: return 0
        if (paths.isEmpty()) return 0
        return withContext(Dispatchers.IO) {
            var n = 0
            for (p in paths) {
                // A file that is already gone still leaves the list.
                if (Storage.delete(app, p) || !Storage.exists(app, p)) n++
            }
            _videos.update { list -> list.filter { it.path !in paths } }
            persist()
            n
        }
    }
    private var appContext: Context? = null

    private val videoExtensions = setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "flv")

    fun init(context: Context) {
        if (store != null) return
        val app = context.applicationContext
        appContext = app
        GofileClient.shared.init(app)
        val ds = DataStoreManager(app)
        store = ds
        val base = app.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: app.filesDir
        folder = File(base, "ToshoDrops").also { it.mkdirs() }
        incoming = File(app.cacheDir, "incoming").also { it.mkdirs() }

        loadJob = scope.launch {
            val loaded = ds.loadDownloads().mapNotNull { decode(it) }.filter { Storage.exists(app, it.path) }
            _videos.update { current -> current + loaded.filter { l -> current.none { it.path == l.path } } }
            persist()
            doCleanup()
        }
        try {
            val req = PeriodicWorkRequestBuilder<CleanupWorker>(1, java.util.concurrent.TimeUnit.DAYS).build()
            WorkManager.getInstance(app)
                .enqueueUniquePeriodicWork("tosho_cleanup", ExistingPeriodicWorkPolicy.KEEP, req)
        } catch (e: Exception) {
        }
    }

    /** Deletes downloads older than the auto-delete setting. Returns how many were removed. */
    suspend fun cleanupExpired(): Int {
        loadJob?.join()
        return doCleanup()
    }

    private suspend fun doCleanup(): Int {
        val ds = store ?: return 0
        val app = appContext ?: return 0
        val days = ds.cleanupDaysFlow.first()
        if (days <= 0) return 0
        val limit = System.currentTimeMillis() - days * 24L * 3600_000L
        val old = _videos.value.filter { it.savedAt in 1 until limit && _active.value[it.releaseId] == null }
        if (old.isEmpty()) return 0
        for (v in old) Storage.delete(app, v.path)
        _videos.update { list -> list.filter { v -> old.none { it.path == v.path } } }
        persist()
        return old.size
    }

    fun start(releaseId: String, title: String, gofileUrls: List<String>) {
        val dir = incoming ?: return
        if (_active.value[releaseId] != null) return
        if (_videos.value.any { it.releaseId == releaseId }) return

        setState(releaseId, DlState.Resolving)
        startService()
        val job = scope.launch {
            val self = coroutineContext[Job]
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
                    val cleanName = safeName(file.name)
                    val partial = File(dir, releaseId.replace(Regex("[^A-Za-z0-9]"), "_") + "_" + cleanName + ".part")
                    val doneBefore = finishedBytes
                    // A dropped connection: retry and resume from the partial file. A refusal from
                    // Gofile is final: asking again is exactly what gets an IP blocked.
                    var attempt = 0
                    while (true) {
                        try {
                            gofile.download(file, partial, token) { bytes ->
                                self?.ensureActive()
                                val p = ((doneBefore + bytes).toFloat() / totalSize).coerceIn(0f, 1f)
                                setState(releaseId, DlState.Running(p, index + 1, chosen.size))
                            }
                            break
                        } catch (e: GofileClient.Refused) {
                            throw e
                        } catch (e: IOException) {
                            attempt++
                            if (attempt >= MAX_RETRIES) throw e
                            delay(5000L * attempt)
                        }
                    }
                    finishedBytes += file.size
                    setState(releaseId, DlState.Resolving)
                    val bytes = partial.length()
                    val saved = save(partial, cleanName)
                    _videos.update { listOf(DownloadedVideo(releaseId, title, saved.first, System.currentTimeMillis(), saved.second, bytes)) + it }
                    persist()
                }
                clearState(releaseId)
            } catch (e: CancellationException) {
                clearState(releaseId)
                dropPartials(releaseId.replace(Regex("[^A-Za-z0-9]"), "_") + "_")
                throw e
            } catch (e: Exception) {
                val msg = when (e) {
                    is java.net.ConnectException, is java.io.InterruptedIOException, is java.net.UnknownHostException ->
                        "Can't reach Gofile. Your network may block it - try a VPN or mobile data."
                    else -> e.localizedMessage ?: "Download failed"
                }
                clearState(releaseId)
                _failures.tryEmit(DownloadFailure(msg, gofileUrls.first()))
            }
        }
        track(releaseId, job)
    }

    /** Browser download: [url] is a direct file link (with the page's cookies and agent). */
    fun startWeb(url: String, userAgent: String, cookie: String, referer: String, fileName: String, mime: String) {
        val dir = incoming ?: return
        val key = "web:" + url
        if (_active.value[key] != null) return
        val name = safeName(fileName).ifBlank { "download" }
        setState(key, DlState.Resolving)
        startService()
        val job = scope.launch {
            val self = coroutineContext[Job]
            val partial = File(dir, "web_" + Integer.toHexString(url.hashCode()) + ".part")
            try {
                val client = OkHttpClient.Builder()
                    .followRedirects(true)
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(60, TimeUnit.SECONDS)
                    .build()
                val b = Request.Builder().url(url).header("User-Agent", userAgent)
                if (cookie.isNotBlank()) b.header("Cookie", cookie)
                if (referer.isNotBlank()) b.header("Referer", referer)
                client.newCall(b.build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Server said " + resp.code)
                    val body = resp.body ?: throw IOException("Empty response")
                    val total = body.contentLength()
                    var done = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(partial).use { out ->
                            val buf = ByteArray(128 * 1024)
                            var lastEmit = 0L
                            while (true) {
                                self?.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                if (total > 0 && now - lastEmit > 250) {
                                    lastEmit = now
                                    setState(key, DlState.Running((done.toFloat() / total).coerceIn(0f, 1f), 1, 1))
                                }
                            }
                        }
                    }
                }
                setState(key, DlState.Resolving)
                val finalName = if (File(name).extension.isEmpty()) {
                    val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                    if (ext != null) "$name.$ext" else name
                } else name
                val bytes = partial.length()
                val saved = save(partial, finalName)
                _videos.update { listOf(DownloadedVideo(key, finalName, saved.first, System.currentTimeMillis(), saved.second, bytes)) + it }
                persist()
                clearState(key)
            } catch (e: CancellationException) {
                partial.delete()
                clearState(key)
                throw e
            } catch (e: Exception) {
                partial.delete()
                clearState(key)
                _failures.tryEmit(DownloadFailure(e.localizedMessage ?: "Download failed", ""))
            }
        }
        track(key, job)
    }

    /** Moves a finished temp file to the chosen place. Falls back to the app folder on failure. */
    private suspend fun save(partial: File, name: String): Pair<String, String> {
        val app = appContext ?: throw IOException("Not ready")
        val ds = store ?: throw IOException("Not ready")
        val mode = ds.storageModeFlow.first()
        val tree = ds.storageTreeUriFlow.first()
        return try {
            val r = Storage.publish(app, partial, name, mode, tree)
            partial.delete()
            r
        } catch (e: Exception) {
            val dir = folder ?: throw IOException("Could not save the file")
            val target = uniqueFile(dir, name)
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            target.absolutePath to target.name
        }
    }

    /** Returns an error message, or null when the rename worked. */
    fun rename(oldPath: String, newName: String): String? {
        val app = appContext ?: return "Not ready"
        val current = _videos.value.firstOrNull { it.path == oldPath } ?: return "File not found"
        var clean = safeName(newName.trim())
        if (clean.isBlank()) return "Name can't be empty"
        val oldExt = current.name.substringAfterLast('.', "")
        if (File(clean).extension.isEmpty() && oldExt.isNotEmpty()) clean += ".$oldExt"
        if (clean == current.name) return null
        val newPath = try {
            Storage.rename(app, oldPath, clean)
        } catch (e: IOException) {
            return e.localizedMessage ?: "Rename failed"
        }
        _videos.update { list ->
            list.map { if (it.path == oldPath) it.copy(path = newPath, fileName = clean) else it }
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

    private const val MAX_RETRIES = 3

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

    private fun encode(v: DownloadedVideo) =
        listOf(v.releaseId, v.path, v.title.replace('\t', ' '), v.savedAt.toString(), v.fileName.replace('\t', ' '), v.size.toString())
            .joinToString("\t")

    private fun decode(line: String): DownloadedVideo? {
        val parts = line.split("\t")
        if (parts.size < 3) return null
        val savedAt = parts.getOrNull(3)?.toLongOrNull() ?: System.currentTimeMillis()
        return DownloadedVideo(parts[0], parts[2], parts[1], savedAt, parts.getOrNull(4) ?: "", parts.getOrNull(5)?.toLongOrNull() ?: 0L)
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
