package com.tosho.gofilebot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Followed shows and ignored rippers, kept in memory so Compose screens can read them directly. */
object Rules {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ds: DataStoreManager? = null

    var followed by mutableStateOf<Set<String>>(emptySet())
        private set
    var ignored by mutableStateOf<Set<String>>(emptySet())
        private set
    private var followedKeys: Set<String> = emptySet()
    private var ignoredKeys: Set<String> = emptySet()

    fun init(store: DataStoreManager) {
        if (ds != null) return
        ds = store
        scope.launch { store.followedFlow.collect { followed = it; followedKeys = it.map(::norm).toSet() } }
        scope.launch { store.ignoredRippersFlow.collect { ignored = it; ignoredKeys = it.map(::norm).toSet() } }
    }

    private fun norm(s: String) = ReleaseNotifier.normName(s)

    fun showOf(title: String): String = TitleParser.showName(title).trim()

    fun isFollowing(title: String): Boolean = norm(showOf(title)) in followedKeys
    fun isIgnored(ripper: String): Boolean = ripper.isNotBlank() && norm(ripper) in ignoredKeys

    fun follow(title: String) {
        val show = showOf(title)
        val store = ds ?: return
        if (show.isNotBlank()) scope.launch { store.addFollowed(show); ToshoScanWorker.refreshSchedule(store.appContext(), store) }
    }

    fun unfollow(title: String) {
        val store = ds ?: return
        val k = norm(showOf(title))
        val match = followed.firstOrNull { norm(it) == k } ?: return
        scope.launch { store.removeFollowed(match) }
    }

    fun ignore(ripper: String) {
        val store = ds ?: return
        scope.launch { store.addIgnoredRipper(ripper) }
    }

    fun unignore(name: String) {
        val store = ds ?: return
        scope.launch { store.removeIgnoredRipper(name) }
    }
}
