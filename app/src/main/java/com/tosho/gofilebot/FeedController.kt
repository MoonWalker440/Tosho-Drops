package com.tosho.gofilebot

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** One file of a release that contains several files. [id] is unique per file. */
@Immutable
data class MultiFile(val id: String, val url: String, val name: String)

sealed class GofileLookup {
    object Loading : GofileLookup()
    @Immutable
    data class Ready(val urls: List<String>) : GofileLookup()
    /** The release has several files, each with its own Gofile link. */
    @Immutable
    data class Multi(val files: List<MultiFile>) : GofileLookup()
    object None : GofileLookup()
    object Error : GofileLookup()
}

/** Holds the feed list + per-row Gofile lookups so they survive page switches. */
@Stable
class FeedController(private val scope: CoroutineScope) {
    private val api = ToshoApiClient()
    private val gate = Semaphore(3)
    private val seen = HashSet<String>()
    private var page = 0
    private var gen = 0
    private var serverQuery = ""
    private val searchTextCache = HashMap<String, String>()
    private val infoCache = HashMap<String, TitleInfo>()

    /** What the user typed in the search bar, e.g. "#SubsNoJutsu 1080p #x265". */
    var query by mutableStateOf("")
        private set
    var searchOpen by mutableStateOf(false)
        private set
    /** Pages read since the current search started (caps auto-loading). */
    var searchPages by mutableStateOf(0)
        private set

    val items = mutableStateListOf<FeedItem>()

    /** Kept here so the scroll position survives switching pages. */
    val listState = androidx.compose.foundation.lazy.LazyListState()
    val lookups = KeyedState<String, GofileLookup>()


    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var endReached by mutableStateOf(false)
        private set

    fun refresh() {
        gen++
        loading = false
        page = 0
        searchPages = 0
        seen.clear()
        shown.clear()
        items.clear()
        lookups.clear()
        endReached = false
        error = null
        loadMore()
    }

    private val shown = HashSet<String>()

    /** True the first time a row is put on screen (it then plays its entrance animation). */
    fun firstShow(id: String): Boolean = shown.add(id)

    fun openSearch() { searchOpen = true }

    fun closeSearch() {
        searchOpen = false
        resFilter = ""
        dualOnly = false
        gofileOnly = false
        updateQuery("")
    }

    // ---- Quick filters shown under the search bar
    /** "" = any, else "4K", "1080p", "720p" or "480p". */
    var resFilter by mutableStateOf("")
        private set
    var dualOnly by mutableStateOf(false)
        private set
    var gofileOnly by mutableStateOf(false)
        private set

    val filtersActive: Boolean get() = resFilter.isNotEmpty() || dualOnly || gofileOnly

    fun setResFilter(v: String) { resFilter = if (resFilter == v) "" else v; searchPages = 0 }
    fun toggleDual() { dualOnly = !dualOnly; searchPages = 0 }
    fun toggleGofile() { gofileOnly = !gofileOnly; searchPages = 0 }

    /** Words (not #tags) go to AnimeTosho's own search; #tags and 1080p-style words filter locally. */
    fun updateQuery(q: String) {
        query = q
        val plain = q.split(' ', ',')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString(" ")
        if (plain != serverQuery) {
            serverQuery = plain
            refresh()
        } else {
            searchPages = 0
        }
    }

    /** Tapping a tag adds it to the search, tapping it again takes it out. */
    fun toggleTag(tag: String) {
        val key = tag.trimStart('#').lowercase()
        val parts = query.split(' ').filter { it.isNotBlank() }
        val has = parts.any { it.trimStart('#').lowercase() == key }
        val next = if (has) parts.filterNot { it.trimStart('#').lowercase() == key } else parts + tag
        searchOpen = true
        updateQuery(next.joinToString(" "))
    }

    /** Tags, show name and links of a release, parsed once per release. */
    fun info(item: FeedItem): TitleInfo =
        infoCache.getOrPut(item.id) { TitleParser.parse(item.title, item.uploader) }

    private fun searchText(item: FeedItem): String =
        searchTextCache.getOrPut(item.id) { (item.title + " " + info(item).tagLine).lowercase() }

    /** Items that match every word typed in the search bar. */
    fun visible(): List<FeedItem> {
        val tokens = TitleParser.searchTokens(query)
        val hidden = Rules.ignored
        if (tokens.isEmpty() && !filtersActive && hidden.isEmpty()) return items
        val res = resFilter
        val dual = dualOnly
        val ddlOnly = gofileOnly
        return items.filter { item ->
            if (hidden.isNotEmpty() && Rules.isIgnored(item.uploader)) return@filter false
            if (tokens.isNotEmpty()) {
                val text = searchText(item)
                if (!tokens.all { text.contains(it) }) return@filter false
            }
            if (res.isNotEmpty() || dual) {
                val tags = info(item).tags
                if (res.isNotEmpty() && tags.none { it.kind == TagKind.RESOLUTION && it.text.trimStart('#').equals(res, true) }) return@filter false
                if (dual && tags.none { it.kind == TagKind.DUAL }) return@filter false
            }
            // Releases whose Gofile lookup says "no link" are hidden; ones not looked up yet stay.
            if (ddlOnly && lookups[item.id] is GofileLookup.None) return@filter false
            true
        }
    }

    /** True while a search is active but few rows matched, so more pages should be read. */
    fun wantsMoreForSearch(shown: Int): Boolean =
        (TitleParser.searchTokens(query).isNotEmpty() || filtersActive) && shown < 15 && searchPages < 12

    /** Most common uploaders / quality tags among the loaded rows, shown as quick hashtags. */
    fun suggestions(): List<String> {
        val counts = LinkedHashMap<String, Int>()
        items.forEach { item ->
            info(item).tags.forEach { counts[it.text] = (counts[it.text] ?: 0) + 1 }
        }
        return counts.entries.sortedByDescending { it.value }.take(14).map { it.key }
    }

    fun loadMore() {
        if (loading || endReached) return
        loading = true
        val g = gen
        val q = serverQuery
        scope.launch {
            try {
                val next = page + 1
                val batch = withContext(Dispatchers.IO) { api.fetchFeedPage(next, q) }
                if (g != gen) return@launch
                if (batch == null) {
                    error = "Couldn't load the feed. Check your connection."
                } else {
                    page = next
                    searchPages++
                    val fresh = batch.filter { seen.add(it.id) }
                    items.addAll(fresh)
                    if (fresh.isEmpty()) endReached = true
                    error = null
                }
            } catch (e: Exception) {
                if (g == gen) error = "Couldn't load the feed."
            } finally {
                if (g == gen) loading = false
            }
        }
    }

    /** Fire-and-forget version (used by the retry button). */
    fun ensureLookup(item: FeedItem) {
        scope.launch { loadLookup(item) }
    }

    /**
     * Reads the post page once and keeps only the GoFile link(s). Being a suspend function it
     * stops when the row scrolls away, so fast scrolling does not queue up useless requests.
     */
    suspend fun loadLookup(item: FeedItem) {
        val current = lookups[item.id]
        if (current != null && current !is GofileLookup.Error) return
        lookups[item.id] = GofileLookup.Loading
        try {
            val result: GofileLookup = withContext(Dispatchers.IO) {
                gate.withPermit {
                    try {
                        when (val r = api.fetchPage(item.toshoUrl)) {
                            is PageResult.Links -> {
                                if (r.files.size >= 2) {
                                    GofileLookup.Multi(
                                        r.files.map { f ->
                                            MultiFile(item.id + ":" + codeOf(f.url), f.url, f.name)
                                        }
                                    )
                                } else {
                                    GofileLookup.Ready(r.links.map { it.url })
                                }
                            }
                            is PageResult.NotCached -> GofileLookup.None
                            is PageResult.NotReady -> GofileLookup.None
                            null -> GofileLookup.Error
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        GofileLookup.Error
                    }
                }
            }
            lookups[item.id] = result
        } catch (e: CancellationException) {
            lookups.remove(item.id) // row left the screen before it finished: ask again later
            throw e
        }
    }

    private fun codeOf(url: String): String =
        url.substringAfter("/d/").substringBefore('?').substringBefore('#').trim('/')
}
