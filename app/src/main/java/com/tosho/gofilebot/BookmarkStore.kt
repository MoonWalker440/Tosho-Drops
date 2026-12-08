package com.tosho.gofilebot

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The releases the user bookmarked in the Animetosho Feed. Saved on the phone, newest first. */
object BookmarkStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val saveLock = Mutex()
    private var store: DataStoreManager? = null

    // Nothing is written until the saved list has been read, or it would be overwritten.
    private var ready = false
    private var dirty = false

    @Volatile
    private var latest: List<String> = emptyList()

    /** Newest bookmark first. Main thread only. */
    val items = mutableStateListOf<FeedItem>()

    /** One flag per release id, so a feed row only redraws when ITS bookmark changes. */
    val marked = KeyedState<String, Boolean>()

    fun init(context: Context) {
        if (store != null) return
        val ds = DataStoreManager(context.applicationContext)
        store = ds
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { ds.loadBookmarks().mapNotNull { decode(it) } }
            val have = items.map { it.id }.toSet()
            for (b in loaded) {
                if (b.id in have) continue
                items.add(b)
                marked[b.id] = true
            }
            ready = true
            if (dirty) save()
        }
    }

    fun toggle(item: FeedItem) {
        if (marked[item.id] == true) remove(item.id) else add(item)
    }

    fun add(item: FeedItem) {
        if (marked[item.id] == true) return
        items.add(0, item)
        marked[item.id] = true
        save()
    }

    fun remove(id: String) {
        items.removeAll { it.id == id }
        marked.remove(id)
        save()
    }

    private fun save() {
        val ds = store ?: return
        if (!ready) {
            dirty = true
            return
        }
        latest = items.map { encode(it) }
        scope.launch(Dispatchers.IO) {
            saveLock.withLock { ds.saveBookmarks(latest) }
        }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    private fun encode(f: FeedItem): String = listOf(
        f.id,
        f.timestamp.toString(),
        f.size.toString(),
        clean(f.uploader),
        clean(f.toshoUrl),
        clean(f.nyaaUrl ?: ""),
        clean(f.title)
    ).joinToString("\t")

    private fun decode(line: String): FeedItem? {
        val p = line.split("\t", limit = 7)
        if (p.size < 7 || p[0].isBlank()) return null
        return FeedItem(
            id = p[0],
            title = p[6],
            toshoUrl = p[4],
            nyaaUrl = p[5].ifBlank { null },
            timestamp = p[1].toLongOrNull() ?: 0L,
            uploader = p[3],
            size = p[2].toLongOrNull() ?: 0L
        )
    }
}
