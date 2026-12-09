package com.tosho.gofilebot

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.dataStore by preferencesDataStore(name = "tosho_bot_prefs")

class DataStoreManager(private val context: Context) {
    fun appContext(): Context = context

    companion object {
        val BOT_TOKEN = stringPreferencesKey("bot_token")
        val CHAT_ID = stringPreferencesKey("chat_id")
        val BOT_RUNNING = booleanPreferencesKey("bot_running")
        val BLOCKED_UPLOADERS = stringSetPreferencesKey("blocked_uploaders")

        /** Releases already sent to Telegram. */
        val POSTED_IDS = stringSetPreferencesKey("posted_ids")

        /** Releases we decided never to post (blocked uploader, not cached, expired ...). */
        val IGNORED_IDS = stringSetPreferencesKey("ignored_ids")

        /** Releases waiting for their GoFile link. Entries look like "id@firstSeenMillis". */
        val PENDING_IDS = stringSetPreferencesKey("pending_ids")

        /** GoFile links already sent. Entries look like "millis|url". */
        val POSTED_LINKS = stringSetPreferencesKey("posted_links")

        val LOG_HISTORY = stringPreferencesKey("log_history")

        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DEFAULT_HOME = stringPreferencesKey("default_home")
        val DOWNLOADS = stringPreferencesKey("downloads")
        val BOOKMARKS = stringPreferencesKey("bookmarks")

        val SCAN_INTERVAL_HOURS = intPreferencesKey("scan_interval_hours")
        val NOTIFY_ENABLED = booleanPreferencesKey("notify_enabled")
        val WATCH_UPLOADERS = stringSetPreferencesKey("watch_uploaders")
        val NOTIFIED_IDS = stringSetPreferencesKey("notified_ids")
        val WINDOW_ENABLED = booleanPreferencesKey("post_window_enabled")
        val WINDOW_START = intPreferencesKey("post_window_start")
        val WINDOW_END = intPreferencesKey("post_window_end")
        val STORAGE_MODE = stringPreferencesKey("storage_mode")
        val STORAGE_TREE_URI = stringPreferencesKey("storage_tree_uri")
        val CLEANUP_DAYS = intPreferencesKey("cleanup_days")
        val AUTO_ENABLED = booleanPreferencesKey("auto_dl_enabled")
        val AUTO_RIPPERS = stringSetPreferencesKey("auto_dl_rippers")
        val AUTO_TITLES = stringSetPreferencesKey("auto_dl_titles")
        val AUTO_SEEN = stringSetPreferencesKey("auto_dl_seen")
        val AUTO_PENDING = stringSetPreferencesKey("auto_dl_pending")
        val AUTO_BOTH = booleanPreferencesKey("auto_dl_both")
        val AUTO_QUALITY = stringPreferencesKey("auto_dl_quality")
        val AUTO_SKIP_DUP = booleanPreferencesKey("auto_dl_skip_dup")
        val AUTO_WIFI = booleanPreferencesKey("auto_dl_wifi")
        val AUTO_CHARGING = booleanPreferencesKey("auto_dl_charging")
        val POSITIONS = stringSetPreferencesKey("play_positions")
        val SUB_LANG = stringPreferencesKey("pref_sub_lang")
        val AUDIO_LANG = stringPreferencesKey("pref_audio_lang")
        val FOLLOWED = stringSetPreferencesKey("followed_shows")
        val IGNORED_RIPPERS = stringSetPreferencesKey("ignored_rippers")
        val FOLLOW_SEEN = stringSetPreferencesKey("follow_seen")

        private const val MAX_POSTED = 800
        private const val MAX_IGNORED = 1500
        private const val MAX_PENDING = 300
        private const val MAX_LINKS = 3000
    }

    val botTokenFlow: Flow<String> = context.dataStore.data.map { it[BOT_TOKEN] ?: "" }
    val chatIdFlow: Flow<String> = context.dataStore.data.map { it[CHAT_ID] ?: "" }
    val isRunningFlow: Flow<Boolean> = context.dataStore.data.map { it[BOT_RUNNING] ?: false }
    val blockedUploadersFlow: Flow<Set<String>> = context.dataStore.data.map { it[BLOCKED_UPLOADERS] ?: emptySet() }
    val pendingIdsFlow: Flow<Set<String>> = context.dataStore.data.map { it[PENDING_IDS] ?: emptySet() }
    val postedIdsFlow: Flow<Set<String>> = context.dataStore.data.map { it[POSTED_IDS] ?: emptySet() }
    val logsFlow: Flow<List<String>> = context.dataStore.data.map {
        (it[LOG_HISTORY] ?: "").split("\n").filter { line -> line.isNotBlank() }
    }

    val themeModeFlow: Flow<String> = context.dataStore.data.map { it[THEME_MODE] ?: "amoled" }
    val defaultHomeFlow: Flow<String> = context.dataStore.data.map { it[DEFAULT_HOME] ?: "bot" }

    // ---- New-release notifications for chosen uploaders
    val notifyEnabledFlow: Flow<Boolean> = context.dataStore.data.map { it[NOTIFY_ENABLED] ?: false }
    val watchUploadersFlow: Flow<Set<String>> = context.dataStore.data.map { it[WATCH_UPLOADERS] ?: emptySet() }

    suspend fun setNotifyEnabled(on: Boolean) { context.dataStore.edit { it[NOTIFY_ENABLED] = on } }

    suspend fun addWatchUploader(name: String) {
        val clean = name.trim().trimStart('#')
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = prefs[WATCH_UPLOADERS]?.toMutableSet() ?: mutableSetOf()
            if (current.none { ReleaseNotifier.normName(it) == ReleaseNotifier.normName(clean) }) current.add(clean)
            prefs[WATCH_UPLOADERS] = current
        }
    }

    suspend fun removeWatchUploader(name: String) {
        context.dataStore.edit { prefs ->
            prefs[WATCH_UPLOADERS] = (prefs[WATCH_UPLOADERS] ?: emptySet()).filterNot { it == name }.toSet()
        }
    }

    /** True when alerts are switched on and at least one uploader is being watched. */
    suspend fun notificationsActive(): Boolean =
        notifyEnabledFlow.first() && watchUploadersFlow.first().isNotEmpty()

    suspend fun getNotifiedIds(): Set<String> = context.dataStore.data.first()[NOTIFIED_IDS] ?: emptySet()

    suspend fun markNotified(id: String) {
        context.dataStore.edit { prefs ->
            prefs[NOTIFIED_IDS] = trimByNewestId((prefs[NOTIFIED_IDS] ?: emptySet()) + id, 1500) { it }
        }
    }

    // ---- Auto-download rules (a ripper box and a title box)
    val autoEnabledFlow: Flow<Boolean> = context.dataStore.data.map { it[AUTO_ENABLED] ?: false }
    val autoRippersFlow: Flow<Set<String>> = context.dataStore.data.map { it[AUTO_RIPPERS] ?: emptySet() }
    val autoTitlesFlow: Flow<Set<String>> = context.dataStore.data.map { it[AUTO_TITLES] ?: emptySet() }

    suspend fun setAutoEnabled(on: Boolean) { context.dataStore.edit { it[AUTO_ENABLED] = on } }

    suspend fun addAutoRule(isRipper: Boolean, value: String) {
        val clean = value.trim()
        if (clean.isEmpty()) return
        val key = if (isRipper) AUTO_RIPPERS else AUTO_TITLES
        context.dataStore.edit { prefs ->
            val cur = prefs[key]?.toMutableSet() ?: mutableSetOf()
            if (cur.none { ReleaseNotifier.normName(it) == ReleaseNotifier.normName(clean) }) cur.add(clean)
            prefs[key] = cur
        }
    }

    suspend fun removeAutoRule(isRipper: Boolean, value: String) {
        val key = if (isRipper) AUTO_RIPPERS else AUTO_TITLES
        context.dataStore.edit { prefs -> prefs[key] = (prefs[key] ?: emptySet()).filterNot { it == value }.toSet() }
    }

    /** True when auto-download is on and at least one rule exists. */
    suspend fun autoActive(): Boolean =
        autoEnabledFlow.first() && (autoRippersFlow.first().isNotEmpty() || autoTitlesFlow.first().isNotEmpty())

    /** True when the repeating check has any job to do. */
    suspend fun scansNeeded(): Boolean = isRunningFlow.first() || notificationsActive() || autoActive() || followActive()

    suspend fun getAutoSeen(): Set<String> = context.dataStore.data.first()[AUTO_SEEN] ?: emptySet()

    suspend fun markAutoSeen(id: String) {
        context.dataStore.edit { prefs ->
            prefs[AUTO_SEEN] = trimByNewestId((prefs[AUTO_SEEN] ?: emptySet()) + id, 1500) { it }
            prefs[AUTO_PENDING] = (prefs[AUTO_PENDING] ?: emptySet()).filterNot { it.substringBefore('@') == id }.toSet()
        }
    }

    /** Matching releases still waiting for their Gofile link: id -> first seen (millis). */
    suspend fun getAutoPending(): Map<String, Long> {
        val now = System.currentTimeMillis()
        val out = LinkedHashMap<String, Long>()
        for (e in context.dataStore.data.first()[AUTO_PENDING] ?: emptySet()) {
            val id = e.substringBefore('@')
            if (id.isNotBlank()) out[id] = e.substringAfter('@', "").toLongOrNull() ?: now
        }
        return out
    }

    suspend fun addAutoPending(id: String) {
        val now = System.currentTimeMillis()
        context.dataStore.edit { prefs ->
            val cur = prefs[AUTO_PENDING] ?: emptySet()
            if (cur.none { it.substringBefore('@') == id }) prefs[AUTO_PENDING] = cur + (id + "@" + now)
        }
    }

    suspend fun setThemeMode(key: String) { context.dataStore.edit { it[THEME_MODE] = key } }
    suspend fun setDefaultHome(key: String) { context.dataStore.edit { it[DEFAULT_HOME] = key } }

    /** How often the bot checks the site, in hours (1, 2, 3, 6, 12 or 24). */
    val scanIntervalHoursFlow: Flow<Int> =
        context.dataStore.data.map { it[SCAN_INTERVAL_HOURS] ?: ScanSchedule.DEFAULT_HOURS }

    /** Optional daily hours during which the bot is allowed to post. */
    val postWindowFlow: Flow<PostWindow> = context.dataStore.data.map {
        PostWindow(
            enabled = it[WINDOW_ENABLED] ?: false,
            startMin = it[WINDOW_START] ?: (8 * 60),
            endMin = it[WINDOW_END] ?: (23 * 60)
        )
    }

    /** "public" (Movies/ToshoDrops) or "custom" (a folder the user picked). */
    val storageModeFlow: Flow<String> = context.dataStore.data.map { it[STORAGE_MODE] ?: Storage.MODE_PUBLIC }
    val storageTreeUriFlow: Flow<String> = context.dataStore.data.map { it[STORAGE_TREE_URI] ?: "" }

    /** Days after which downloads are deleted; 0 = never. */
    val cleanupDaysFlow: Flow<Int> = context.dataStore.data.map { it[CLEANUP_DAYS] ?: 0 }

    suspend fun setStorage(mode: String, treeUri: String) {
        context.dataStore.edit { it[STORAGE_MODE] = mode; it[STORAGE_TREE_URI] = treeUri }
    }
    suspend fun setCleanupDays(days: Int) { context.dataStore.edit { it[CLEANUP_DAYS] = days } }

    suspend fun setScanIntervalHours(hours: Int) { context.dataStore.edit { it[SCAN_INTERVAL_HOURS] = hours } }
    suspend fun setWindowEnabled(on: Boolean) { context.dataStore.edit { it[WINDOW_ENABLED] = on } }
    suspend fun setWindowStart(minutes: Int) { context.dataStore.edit { it[WINDOW_START] = minutes } }
    suspend fun setWindowEnd(minutes: Int) { context.dataStore.edit { it[WINDOW_END] = minutes } }

    suspend fun loadDownloads(): List<String> =
        (context.dataStore.data.first()[DOWNLOADS] ?: "").split("\n").filter { it.isNotBlank() }

    suspend fun saveDownloads(entries: List<String>) {
        context.dataStore.edit { it[DOWNLOADS] = entries.joinToString("\n") }
    }
    suspend fun loadBookmarks(): List<String> =
        (context.dataStore.data.first()[BOOKMARKS] ?: "").split("\n").filter { it.isNotBlank() }

    suspend fun saveBookmarks(entries: List<String>) {
        context.dataStore.edit { it[BOOKMARKS] = entries.joinToString("\n") }
    }

    suspend fun saveCredentials(token: String, chatId: String) {
        context.dataStore.edit {
            it[BOT_TOKEN] = token.trim()
            it[CHAT_ID] = chatId.trim()
        }
    }

    suspend fun setBotRunning(running: Boolean) {
        context.dataStore.edit { it[BOT_RUNNING] = running }
    }

    suspend fun addBlockedUploader(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = prefs[BLOCKED_UPLOADERS]?.toMutableSet() ?: mutableSetOf()
            current.add(clean)
            prefs[BLOCKED_UPLOADERS] = current
        }
        appendLog("Blocked uploader: " + clean)
    }

    suspend fun removeBlockedUploader(name: String) {
        val clean = name.trim()
        context.dataStore.edit { prefs ->
            val current = prefs[BLOCKED_UPLOADERS]?.toMutableSet() ?: mutableSetOf()
            val match = current.firstOrNull { it.equals(clean, ignoreCase = true) }
            if (match != null) {
                current.remove(match)
                prefs[BLOCKED_UPLOADERS] = current
            }
        }
        appendLog("Removed uploader from blocklist: " + clean)
    }

    suspend fun getBlockedUploaders(): Set<String> = blockedUploadersFlow.first()
    suspend fun getPostedIds(): Set<String> = postedIdsFlow.first()
    suspend fun getIgnoredIds(): Set<String> = context.dataStore.data.first()[IGNORED_IDS] ?: emptySet()

    /** Pending releases as id -> time first seen (millis). */
    suspend fun getPendingEntries(): Map<String, Long> {
        val now = System.currentTimeMillis()
        val result = LinkedHashMap<String, Long>()
        for (entry in pendingIdsFlow.first()) {
            val id = entry.substringBefore('@')
            if (id.isBlank()) continue
            result[id] = entry.substringAfter('@', "").toLongOrNull() ?: now
        }
        return result
    }

    /** URLs of GoFile links that were already sent to Telegram. */
    suspend fun getPostedLinkUrls(): Set<String> {
        val stored = context.dataStore.data.first()[POSTED_LINKS] ?: emptySet()
        return stored.map { it.substringAfter('|') }.toSet()
    }

    suspend fun addPending(id: String) {
        val now = System.currentTimeMillis()
        context.dataStore.edit { prefs ->
            val current = prefs[PENDING_IDS] ?: emptySet()
            if (current.none { it.substringBefore('@') == id }) {
                prefs[PENDING_IDS] = trimByNewestId(current + (id + "@" + now), MAX_PENDING) { it.substringBefore('@') }
            }
        }
    }

    /** Saves a successful post right away, so a later crash can never cause a repost. */
    suspend fun markPosted(id: String, urls: List<String>) {
        val now = System.currentTimeMillis()
        context.dataStore.edit { prefs ->
            prefs[POSTED_IDS] = trimByNewestId((prefs[POSTED_IDS] ?: emptySet()) + id, MAX_POSTED) { it }
            prefs[PENDING_IDS] = (prefs[PENDING_IDS] ?: emptySet())
                .filterNot { it.substringBefore('@') == id }.toSet()

            val links = (prefs[POSTED_LINKS] ?: emptySet()).toMutableSet()
            urls.forEach { links.add(now.toString() + "|" + it) }
            prefs[POSTED_LINKS] = if (links.size <= MAX_LINKS) {
                links
            } else {
                links.sortedByDescending { it.substringBefore('|').toLongOrNull() ?: 0L }.take(MAX_LINKS).toSet()
            }
        }
    }

    /** Marks a release as handled without posting it. */
    suspend fun markIgnored(id: String) {
        context.dataStore.edit { prefs ->
            prefs[IGNORED_IDS] = trimByNewestId((prefs[IGNORED_IDS] ?: emptySet()) + id, MAX_IGNORED) { it }
            prefs[PENDING_IDS] = (prefs[PENDING_IDS] ?: emptySet())
                .filterNot { it.substringBefore('@') == id }.toSet()
        }
    }

    // ---- Auto-download extras
    val autoBothFlow: Flow<Boolean> = context.dataStore.data.map { it[AUTO_BOTH] ?: false }
    val autoQualityFlow: Flow<String> = context.dataStore.data.map { it[AUTO_QUALITY] ?: "" }
    val autoSkipDupFlow: Flow<Boolean> = context.dataStore.data.map { it[AUTO_SKIP_DUP] ?: true }
    val autoWifiFlow: Flow<Boolean> = context.dataStore.data.map { it[AUTO_WIFI] ?: false }
    val autoChargingFlow: Flow<Boolean> = context.dataStore.data.map { it[AUTO_CHARGING] ?: false }

    suspend fun setAutoBoth(on: Boolean) { context.dataStore.edit { it[AUTO_BOTH] = on } }
    suspend fun setAutoQuality(q: String) { context.dataStore.edit { it[AUTO_QUALITY] = q } }
    suspend fun setAutoSkipDup(on: Boolean) { context.dataStore.edit { it[AUTO_SKIP_DUP] = on } }
    suspend fun setAutoWifi(on: Boolean) { context.dataStore.edit { it[AUTO_WIFI] = on } }
    suspend fun setAutoCharging(on: Boolean) { context.dataStore.edit { it[AUTO_CHARGING] = on } }

    // ---- Playback memory (resume positions, preferred languages)
    suspend fun getPositions(): Set<String> = context.dataStore.data.first()[POSITIONS] ?: emptySet()
    suspend fun savePositions(entries: Set<String>) { context.dataStore.edit { it[POSITIONS] = entries } }
    val subLangFlow: Flow<String> = context.dataStore.data.map { it[SUB_LANG] ?: "" }
    val audioLangFlow: Flow<String> = context.dataStore.data.map { it[AUDIO_LANG] ?: "" }
    suspend fun setSubLang(v: String) { context.dataStore.edit { it[SUB_LANG] = v } }
    suspend fun setAudioLang(v: String) { context.dataStore.edit { it[AUDIO_LANG] = v } }

    // ---- Followed shows and ignored rippers
    val followedFlow: Flow<Set<String>> = context.dataStore.data.map { it[FOLLOWED] ?: emptySet() }
    val ignoredRippersFlow: Flow<Set<String>> = context.dataStore.data.map { it[IGNORED_RIPPERS] ?: emptySet() }

    suspend fun addFollowed(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val cur = prefs[FOLLOWED]?.toMutableSet() ?: mutableSetOf()
            if (cur.none { ReleaseNotifier.normName(it) == ReleaseNotifier.normName(clean) }) cur.add(clean)
            prefs[FOLLOWED] = cur
        }
    }

    suspend fun removeFollowed(name: String) {
        context.dataStore.edit { prefs ->
            prefs[FOLLOWED] = (prefs[FOLLOWED] ?: emptySet()).filterNot { it == name }.toSet()
        }
    }

    suspend fun addIgnoredRipper(name: String) {
        val clean = name.trim().trimStart('#')
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val cur = prefs[IGNORED_RIPPERS]?.toMutableSet() ?: mutableSetOf()
            if (cur.none { ReleaseNotifier.normName(it) == ReleaseNotifier.normName(clean) }) cur.add(clean)
            prefs[IGNORED_RIPPERS] = cur
        }
    }

    suspend fun removeIgnoredRipper(name: String) {
        context.dataStore.edit { prefs ->
            prefs[IGNORED_RIPPERS] = (prefs[IGNORED_RIPPERS] ?: emptySet()).filterNot { it == name }.toSet()
        }
    }

    suspend fun followActive(): Boolean = followedFlow.first().isNotEmpty()

    suspend fun getFollowSeen(): Set<String> = context.dataStore.data.first()[FOLLOW_SEEN] ?: emptySet()

    suspend fun markFollowSeen(id: String) {
        context.dataStore.edit { prefs ->
            prefs[FOLLOW_SEEN] = trimByNewestId((prefs[FOLLOW_SEEN] ?: emptySet()) + id, 800) { it }
        }
    }

    // ---- Backup and restore (everything except the bot token and chat id)
    suspend fun exportBackup(): String {
        val p = context.dataStore.data.first()
        val o = org.json.JSONObject()
        fun arr(set: Set<String>?) = org.json.JSONArray((set ?: emptySet()).toList())
        o.put("version", 1)
        o.put("bookmarks", p[BOOKMARKS] ?: "")
        o.put("autoEnabled", p[AUTO_ENABLED] ?: false)
        o.put("autoRippers", arr(p[AUTO_RIPPERS]))
        o.put("autoTitles", arr(p[AUTO_TITLES]))
        o.put("autoBoth", p[AUTO_BOTH] ?: false)
        o.put("autoQuality", p[AUTO_QUALITY] ?: "")
        o.put("autoSkipDup", p[AUTO_SKIP_DUP] ?: true)
        o.put("autoWifi", p[AUTO_WIFI] ?: false)
        o.put("autoCharging", p[AUTO_CHARGING] ?: false)
        o.put("followed", arr(p[FOLLOWED]))
        o.put("ignoredRippers", arr(p[IGNORED_RIPPERS]))
        o.put("watchUploaders", arr(p[WATCH_UPLOADERS]))
        o.put("blockedUploaders", arr(p[BLOCKED_UPLOADERS]))
        o.put("notifyEnabled", p[NOTIFY_ENABLED] ?: false)
        o.put("cleanupDays", p[CLEANUP_DAYS] ?: 0)
        o.put("scanIntervalHours", p[SCAN_INTERVAL_HOURS] ?: 1)
        o.put("subLang", p[SUB_LANG] ?: "")
        o.put("audioLang", p[AUDIO_LANG] ?: "")
        o.put("theme", p[THEME_MODE] ?: "amoled")
        o.put("home", p[DEFAULT_HOME] ?: "bot")
        return o.toString(2)
    }

    /** Returns how many settings were restored, or throws when the text is not a backup. */
    suspend fun importBackup(text: String): Int {
        val o = org.json.JSONObject(text)
        if (!o.has("version")) throw IllegalArgumentException("This is not a Tosho Drops backup")
        fun set(name: String): Set<String> {
            val a = o.optJSONArray(name) ?: return emptySet()
            return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.toSet()
        }
        var n = 0
        context.dataStore.edit { p ->
            fun union(key: androidx.datastore.preferences.core.Preferences.Key<Set<String>>, add: Set<String>) {
                if (add.isEmpty()) return
                p[key] = (p[key] ?: emptySet()) + add
                n += add.size
            }
            if (o.has("bookmarks")) {
                val have = (p[BOOKMARKS] ?: "").split("\n").filter { it.isNotBlank() }
                val incoming = o.optString("bookmarks").split("\n").filter { it.isNotBlank() }
                val ids = have.map { it.substringBefore('\t') }.toSet()
                val merged = have + incoming.filter { it.substringBefore('\t') !in ids }
                p[BOOKMARKS] = merged.joinToString("\n")
                n += merged.size - have.size
            }
            union(AUTO_RIPPERS, set("autoRippers"))
            union(AUTO_TITLES, set("autoTitles"))
            union(FOLLOWED, set("followed"))
            union(IGNORED_RIPPERS, set("ignoredRippers"))
            union(WATCH_UPLOADERS, set("watchUploaders"))
            union(BLOCKED_UPLOADERS, set("blockedUploaders"))
            if (o.has("autoEnabled")) p[AUTO_ENABLED] = o.optBoolean("autoEnabled")
            if (o.has("autoBoth")) p[AUTO_BOTH] = o.optBoolean("autoBoth")
            if (o.has("autoQuality")) p[AUTO_QUALITY] = o.optString("autoQuality")
            if (o.has("autoSkipDup")) p[AUTO_SKIP_DUP] = o.optBoolean("autoSkipDup", true)
            if (o.has("autoWifi")) p[AUTO_WIFI] = o.optBoolean("autoWifi")
            if (o.has("autoCharging")) p[AUTO_CHARGING] = o.optBoolean("autoCharging")
            if (o.has("notifyEnabled")) p[NOTIFY_ENABLED] = o.optBoolean("notifyEnabled")
            if (o.has("cleanupDays")) p[CLEANUP_DAYS] = o.optInt("cleanupDays")
            if (o.has("scanIntervalHours")) p[SCAN_INTERVAL_HOURS] = o.optInt("scanIntervalHours", 1)
            if (o.has("subLang")) p[SUB_LANG] = o.optString("subLang")
            if (o.has("audioLang")) p[AUDIO_LANG] = o.optString("audioLang")
            if (o.has("theme")) p[THEME_MODE] = o.optString("theme")
            if (o.has("home")) p[DEFAULT_HOME] = o.optString("home")
        }
        return n
    }

    /** Keeps the entries with the highest (newest) numeric id. */
    private fun trimByNewestId(set: Set<String>, max: Int, idOf: (String) -> String): Set<String> {
        if (set.size <= max) return set
        return set.sortedByDescending { idOf(it).toLongOrNull() ?: 0L }.take(max).toSet()
    }

    suspend fun appendLog(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val entry = "[" + time + "] " + message
        context.dataStore.edit { prefs ->
            val existing = (prefs[LOG_HISTORY] ?: "").split("\n").filter { it.isNotBlank() }
            val updated = (listOf(entry) + existing).take(120)
            prefs[LOG_HISTORY] = updated.joinToString("\n")
        }
    }

    suspend fun clearLogs() {
        context.dataStore.edit { it[LOG_HISTORY] = "" }
    }
}
