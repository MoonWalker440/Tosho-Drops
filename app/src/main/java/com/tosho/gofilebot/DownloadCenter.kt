package com.tosho.gofilebot

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class DownloadedVideo(val releaseId: String, val title: String, val path: String) {
    val name: String get() = File(path).name
}

/**
 * Videos already saved on the phone (from earlier versions, which downloaded from Gofile in the
 * app). Gofile no longer allows that, so nothing new is added: this only plays and renames them.
 */
object DownloadCenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saveLock = Mutex()

    private val _videos = MutableStateFlow<List<DownloadedVideo>>(emptyList())
    val videos: StateFlow<List<DownloadedVideo>> = _videos.asStateFlow()

    private var store: DataStoreManager? = null

    fun init(context: Context) {
        if (store != null) return
        val ds = DataStoreManager(context.applicationContext)
        store = ds

        scope.launch {
            val loaded = ds.loadDownloads().mapNotNull { decode(it) }.filter { File(it.path).exists() }
            _videos.update { current -> current + loaded.filter { l -> current.none { it.path == l.path } } }
            persist()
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
}
