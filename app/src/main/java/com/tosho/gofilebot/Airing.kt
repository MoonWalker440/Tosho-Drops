package com.tosho.gofilebot

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** One episode that is about to air. [airingAt] is in seconds. */
data class AiringEntry(
    val scheduleId: Int,
    val mediaId: Int,
    val airingAt: Long,
    val episode: Int,
    val title: String,
    val romaji: String,
    val cover: String,
    val url: String,
    val country: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("sid", scheduleId).put("mid", mediaId).put("at", airingAt).put("ep", episode)
        .put("title", title).put("romaji", romaji).put("cover", cover).put("url", url).put("country", country)

    companion object {
        fun fromJson(o: JSONObject) = AiringEntry(
            o.optInt("sid"), o.optInt("mid"), o.optLong("at"), o.optInt("ep"),
            o.optString("title"), o.optString("romaji"), o.optString("cover"), o.optString("url"), o.optString("country")
        )
    }
}

/** Weekly airing times from AniList's free public API. */
object AiringClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private const val QUERY =
        "query(\$from:Int,\$to:Int,\$page:Int){Page(page:\$page,perPage:50){pageInfo{hasNextPage}" +
            "airingSchedules(airingAt_greater:\$from,airingAt_lesser:\$to,sort:TIME){id airingAt episode " +
            "media{id isAdult countryOfOrigin siteUrl title{romaji english} coverImage{large}}}}}"

    /** Returns null when the request failed (so the caller keeps what it has). */
    suspend fun fetch(fromSec: Long, toSec: Long): List<AiringEntry>? = withContext(Dispatchers.IO) {
        val out = ArrayList<AiringEntry>()
        try {
            var page = 1
            while (page <= 8) {
                val body = JSONObject().put("query", QUERY)
                    .put("variables", JSONObject().put("from", fromSec).put("to", toSec).put("page", page))
                val req = Request.Builder().url("https://graphql.anilist.co")
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                val text = http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
                    ?: return@withContext if (out.isEmpty()) null else out
                out.addAll(parse(text))
                val more = JSONObject(text).optJSONObject("data")?.optJSONObject("Page")
                    ?.optJSONObject("pageInfo")?.optBoolean("hasNextPage") ?: false
                if (!more) break
                page++
            }
            out
        } catch (e: Exception) {
            if (out.isEmpty()) null else out
        }
    }

    internal fun parse(text: String): List<AiringEntry> {
        val arr = JSONObject(text).optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("airingSchedules")
            ?: return emptyList()
        val out = ArrayList<AiringEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val m = o.optJSONObject("media") ?: continue
            if (m.optBoolean("isAdult")) continue
            val t = m.optJSONObject("title")
            val romaji = t?.optString("romaji").orEmpty()
            val english = t?.optString("english").orEmpty().let { if (it == "null") "" else it }
            out.add(
                AiringEntry(
                    scheduleId = o.optInt("id"), mediaId = m.optInt("id"), airingAt = o.optLong("airingAt"),
                    episode = o.optInt("episode"), title = english.ifBlank { romaji }, romaji = romaji,
                    cover = m.optJSONObject("coverImage")?.optString("large").orEmpty(),
                    url = m.optString("siteUrl"), country = m.optString("countryOfOrigin")
                )
            )
        }
        return out
    }
}

/** What the Airing tab shows, and which shows have reminders. Kept in SharedPreferences. */
object AiringStore {
    val entries = mutableStateListOf<AiringEntry>()
    val reminded = mutableStateListOf<Int>()
    var leadMin by mutableStateOf(10)
    var japanOnly by mutableStateOf(true)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var lastLoaded by mutableStateOf(0L)
    private var ready = false

    val LEADS = listOf(0, 10, 30, 60)

    private fun prefs(c: Context) = c.getSharedPreferences("tosho_airing", Context.MODE_PRIVATE)

    @Synchronized
    fun init(c: Context) {
        if (ready) return
        ready = true
        val p = prefs(c)
        reminded.clear()
        reminded.addAll((p.getString("reminded", "") ?: "").split(',').mapNotNull { it.toIntOrNull() })
        leadMin = p.getInt("lead", 10)
        japanOnly = p.getBoolean("jp", true)
        lastLoaded = p.getLong("loaded", 0L)
        try {
            val arr = JSONArray(p.getString("cache", "[]"))
            val list = ArrayList<AiringEntry>()
            for (i in 0 until arr.length()) list.add(AiringEntry.fromJson(arr.getJSONObject(i)))
            entries.clear()
            entries.addAll(list)
        } catch (e: Exception) {
        }
    }

    private fun saveReminded(c: Context) {
        prefs(c).edit().putString("reminded", reminded.joinToString(",")).apply()
    }

    fun setLead(c: Context, min: Int, follows: Set<String>) {
        leadMin = min
        prefs(c).edit().putInt("lead", min).apply()
        AiringScheduler.scheduleAll(c, entries.toList(), follows)
    }

    fun setJapanOnly(c: Context, on: Boolean) {
        japanOnly = on
        prefs(c).edit().putBoolean("jp", on).apply()
    }

    /** True when the show is followed in the feed (matched by name). */
    fun follows(follows: Set<String>, e: AiringEntry): Boolean {
        if (follows.isEmpty()) return false
        val keys = follows.map { ReleaseNotifier.normName(it) }.toSet()
        return ReleaseNotifier.normName(TitleParser.showName(e.title)) in keys ||
            ReleaseNotifier.normName(TitleParser.showName(e.romaji)) in keys
    }

    fun isOn(follows: Set<String>, e: AiringEntry): Boolean = e.mediaId in reminded || follows(follows, e)

    fun toggle(c: Context, e: AiringEntry) {
        if (e.mediaId in reminded) {
            reminded.remove(e.mediaId)
            entries.filter { it.mediaId == e.mediaId }.forEach { AiringScheduler.cancel(c, it) }
        } else {
            reminded.add(e.mediaId)
            entries.filter { it.mediaId == e.mediaId }.forEach { AiringScheduler.schedule(c, it, leadMin) }
        }
        saveReminded(c)
    }

    /** Stores a fresh list, then plans a reminder for every reminded or followed show. */
    fun apply(c: Context, list: List<AiringEntry>, follows: Set<String>) {
        entries.clear()
        entries.addAll(list)
        lastLoaded = System.currentTimeMillis()
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs(c).edit().putString("cache", arr.toString()).putLong("loaded", lastLoaded).apply()
        AiringScheduler.scheduleAll(c, list, follows)
    }

    suspend fun refresh(c: Context, follows: Set<String>) {
        if (loading) return
        loading = true
        try {
            val now = System.currentTimeMillis() / 1000
            val list = AiringClient.fetch(now - 6 * 3600, now + 7 * 86400L)
            if (list == null) failed = entries.isEmpty() else { failed = false; apply(c, list, follows) }
        } finally {
            loading = false
        }
    }
}

/** Plans one phone notification per episode with WorkManager. */
object AiringScheduler {
    fun schedule(c: Context, e: AiringEntry, leadMin: Int) {
        val nowMs = System.currentTimeMillis()
        val airMs = e.airingAt * 1000L
        if (airMs <= nowMs) return
        val delay = (airMs - leadMin * 60_000L - nowMs).coerceAtLeast(0L)
        val req = OneTimeWorkRequestBuilder<AiringReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("id" to e.scheduleId, "title" to e.title, "ep" to e.episode, "at" to e.airingAt, "url" to e.url))
            .addTag("airing")
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork("airing_" + e.scheduleId, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(c: Context, e: AiringEntry) {
        WorkManager.getInstance(c).cancelUniqueWork("airing_" + e.scheduleId)
    }

    fun scheduleAll(c: Context, list: List<AiringEntry>, follows: Set<String>) {
        list.forEach { e ->
            if (AiringStore.isOn(follows, e)) schedule(c, e, AiringStore.leadMin) else cancel(c, e)
        }
    }

    /** A light check every 6 hours keeps reminders planned for the coming week. */
    fun ensureSync(c: Context) {
        val req = PeriodicWorkRequestBuilder<AiringSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("airing_sync", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

class AiringReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val title = inputData.getString("title") ?: return Result.success()
        AiringNotifier.show(
            applicationContext, inputData.getInt("id", 0), title,
            inputData.getInt("ep", 0), inputData.getLong("at", 0L)
        )
        return Result.success()
    }
}

class AiringSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        AiringStore.init(c)
        val now = System.currentTimeMillis() / 1000
        val list = AiringClient.fetch(now - 6 * 3600, now + 7 * 86400L) ?: return Result.retry()
        val follows = try { DataStoreManager(c).followedFlow.first() } catch (e: Exception) { emptySet() }
        AiringStore.apply(c, list, follows)
        return Result.success()
    }
}

object AiringNotifier {
    private const val CHANNEL = "tosho_airing"

    fun show(context: Context, id: Int, title: String, episode: Int, airingAtSec: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Airing reminders", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val mins = ((airingAtSec * 1000L - System.currentTimeMillis()) / 60_000L).toInt()
        val whenText = if (mins <= 1) "airs now" else "airs in $mins min"
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java)
                .putExtra("open_page", "airing")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText("Episode $episode $whenText")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (e: SecurityException) {
        }
    }
}

/** A request to open a sidebar page, from a home-screen shortcut or a notification tap. */
object PageRequest {
    var key by mutableStateOf<String?>(null)
}
