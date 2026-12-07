package com.tosho.gofilebot

import androidx.compose.foundation.lazy.LazyListState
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

sealed class DonghuaLookup {
    object Loading : DonghuaLookup()
    @Immutable
    data class Ready(val stream: DonghuaStream) : DonghuaLookup()
    @Immutable
    data class Failed(val message: String) : DonghuaLookup()
}

/** Holds the Donghua list and the per-episode video lookups so they survive page switches. */
@Stable
class DonghuaController(private val scope: CoroutineScope) {
    private val api = DonghuaClient()
    private val gate = Semaphore(2)
    private val seen = HashSet<String>()
    private var page = 0
    private var gen = 0

    val items = mutableStateListOf<DonghuaEpisode>()
    val lookups = KeyedState<String, DonghuaLookup>()
    val listState = LazyListState()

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

    fun loadMore() {
        if (loading || endReached) return
        loading = true
        val g = gen
        scope.launch {
            try {
                val next = page + 1
                val batch = withContext(Dispatchers.IO) { api.fetchEpisodes(next) }
                if (g != gen) return@launch
                if (batch == null) {
                    error = "Couldn't reach animexin.dev. Check your connection."
                } else {
                    page = next
                    val fresh = batch.filter { seen.add(it.id) }
                    items.addAll(fresh)
                    if (fresh.isEmpty()) endReached = true
                    error = null
                }
            } catch (e: Exception) {
                if (g == gen) error = "Couldn't load the episodes."
            } finally {
                if (g == gen) loading = false
            }
        }
    }

    fun retry(ep: DonghuaEpisode) {
        lookups.remove(ep.id)
        scope.launch { lookup(ep) }
    }

    /** Finds the Hardsub English Odysee video of one episode. Stops if the row scrolls away. */
    suspend fun lookup(ep: DonghuaEpisode) {
        val current = lookups[ep.id]
        if (current != null && current !is DonghuaLookup.Failed) return
        lookups[ep.id] = DonghuaLookup.Loading
        try {
            val result: DonghuaLookup = withContext(Dispatchers.IO) {
                gate.withPermit {
                    try {
                        DonghuaLookup.Ready(api.resolve(ep))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DonghuaLookup.Failed(e.localizedMessage ?: "Could not find the video")
                    }
                }
            }
            lookups[ep.id] = result
        } catch (e: CancellationException) {
            lookups.remove(ep.id)
            throw e
        }
    }
}
