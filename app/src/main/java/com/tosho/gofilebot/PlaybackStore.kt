package com.tosho.gofilebot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Remembers where each video stopped, which ones were finished, and the subtitle / audio language
 * the user picked. Files are matched by name (without the extension), so a file watched as a
 * stream and later played from the phone is still the same one.
 */
object PlaybackStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ds: DataStoreManager? = null
    private var loaded = false
    private val map = LinkedHashMap<String, LongArray>() // key -> [position, duration]
    private const val MAX = 300
    private const val DONE_AT = 0.92

    /** Keys of files that were watched to the end. Read from Compose to show a badge. */
    var watched by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Preferred subtitle language ("" = none chosen yet, "off" = subtitles off) and audio language. */
    var subLang by mutableStateOf("")
        private set
    var audioLang by mutableStateOf("")
        private set

    fun key(name: String): String =
        name.substringBeforeLast('.', name).lowercase().filter { it.isLetterOrDigit() }

    fun init(store: DataStoreManager) {
        if (ds != null) return
        ds = store
        scope.launch {
            val saved = store.getPositions()
            synchronized(map) {
                for (e in saved) {
                    val p = e.split("\t")
                    if (p.size < 3) continue
                    val pos = p[1].toLongOrNull() ?: continue
                    val dur = p[2].toLongOrNull() ?: continue
                    map.putIfAbsent(p[0], longArrayOf(pos, dur))
                }
                loaded = true
            }
            subLang = store.subLangFlow.first()
            audioLang = store.audioLangFlow.first()
            publish()
        }
    }

    private fun isDone(a: LongArray) = a[1] > 0 && a[0] >= a[1] * DONE_AT

    private fun publish() {
        val done = synchronized(map) { map.filter { isDone(it.value) }.keys.toSet() }
        watched = done
    }

    /** Where to start this file: 0 for a new or finished file, else the saved position. */
    fun resumeFor(name: String): Long {
        val a = synchronized(map) { map[key(name)] } ?: return 0L
        if (isDone(a) || a[0] < 5_000L) return 0L
        return a[0]
    }

    fun isWatched(title: String): Boolean = key(title) in watched

    fun save(name: String, position: Long, duration: Long) {
        if (duration <= 0 || position < 0) return
        val k = key(name)
        if (k.isEmpty()) return
        synchronized(map) {
            map.remove(k)
            map[k] = longArrayOf(position, duration)
            while (map.size > MAX) map.remove(map.keys.first())
        }
        publish()
        persist()
    }

    private var persisting = false

    private fun persist() {
        val store = ds ?: return
        if (!loaded || persisting) return
        persisting = true
        scope.launch {
            try {
                kotlinx.coroutines.delay(1500)
                val snapshot = synchronized(map) { map.map { it.key + "\t" + it.value[0] + "\t" + it.value[1] }.toSet() }
                store.savePositions(snapshot)
            } finally {
                persisting = false
            }
        }
    }

    fun rememberSubLang(v: String) {
        subLang = v
        val store = ds ?: return
        scope.launch { store.setSubLang(v) }
    }

    fun rememberAudioLang(v: String) {
        audioLang = v
        val store = ds ?: return
        scope.launch { store.setAudioLang(v) }
    }
}

/** Picture-in-picture state shared between the activity and the player. */
object Pip {
    var inPip by mutableStateOf(false)
    @Volatile var playerActive = false
    @Volatile var playing = false
}

/** Set by a notification tap: the saved file the player should open next. */
object LaunchRequest {
    var playPath by mutableStateOf<String?>(null)
}
