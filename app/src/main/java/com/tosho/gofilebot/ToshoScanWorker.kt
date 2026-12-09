package com.tosho.gofilebot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

class ToshoScanWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val dataStore = DataStoreManager(appContext)
    private val toshoApi = ToshoApiClient()
    private val telegramApi = TelegramClient()

    override suspend fun doWork(): Result {
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val window = dataStore.postWindowFlow.first()

        // Only one scan may run at a time. Two scans running together was the main
        // reason the same release got posted twice.
        val result = scanMutex.withLock {
            val botWork = dataStore.isRunningFlow.first() || dataStore.notificationsActive() || manual
            val r = if (!botWork) {
                Result.success()
            } else if (!manual && window.enabled && !ScanSchedule.isInWindow(window, System.currentTimeMillis())) {
                dataStore.appendLog(
                    "Outside posting hours (" + ScanSchedule.formatRange(window) + "). Releases will wait."
                )
                Result.success()
            } else {
                runScan(manual)
            }
            // Auto-download is separate from the bot: it ignores the posting hours.
            try {
                runWatcher()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dataStore.appendLog("Watcher error: " + (e.localizedMessage ?: "error"))
            }
            r
        }

        // Plan the next check (one interval from now, or when the posting hours open).
        if (result !is Result.Failure && dataStore.scansNeeded()) {
            try {
                scheduleNext(applicationContext, dataStore)
            } catch (e: Exception) {
                dataStore.appendLog("Could not schedule next check: " + (e.localizedMessage ?: "error"))
            }
        }
        return result
    }

    /** True when the phone meets the Wi-Fi / charging conditions chosen for auto-downloads. */
    private suspend fun autoConditionsOk(): Boolean {
        if (dataStore.autoWifiFlow.first()) {
            val cm = applicationContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            if (cm.isActiveNetworkMetered) return false
        }
        if (dataStore.autoChargingFlow.first()) {
            val i = applicationContext.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val plugged = i?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            if (plugged == 0) return false
        }
        return true
    }

    /**
     * One pass over new releases for two jobs: notify about episodes of followed shows, and start
     * downloads for releases that match the auto-download rules from Settings.
     */
    private suspend fun runWatcher() {
        val autoOn = dataStore.autoActive()
        val followOn = dataStore.followActive()
        if (!autoOn && !followOn) return

        val rippers = dataStore.autoRippersFlow.first().map { ReleaseNotifier.normName(it) }.filter { it.isNotEmpty() }
        val titles = dataStore.autoTitlesFlow.first().map { ReleaseNotifier.normName(it) }.filter { it.isNotEmpty() }
        val both = dataStore.autoBothFlow.first()
        val quality = dataStore.autoQualityFlow.first()
        val skipDup = dataStore.autoSkipDupFlow.first()
        val followed = dataStore.followedFlow.first().map { ReleaseNotifier.normName(it) }.toSet()

        val seen = dataStore.getAutoSeen()
        val pending = dataStore.getAutoPending()
        val firstRun = seen.isEmpty() && pending.isEmpty()

        // First run: only note what is already there, so old releases are never downloaded.
        val ids = if (firstRun) toshoApi.fetchLatestFeedIds()
        else toshoApi.fetchNewFeedIds(seen, ScanSchedule.pagesFor(dataStore.scanIntervalHoursFlow.first()))
        if (firstRun) {
            ids.forEach { dataStore.markAutoSeen(it) }
            dataStore.appendLog("Watcher ready. It handles releases that come from now on.")
            return
        }

        val toCheck = (pending.keys + ids).filterNot { seen.contains(it) }.distinct()
            .sortedBy { it.toLongOrNull() ?: Long.MAX_VALUE }.takeLast(MAX_PER_SCAN)
        if (toCheck.isEmpty()) return

        try { DownloadCenter.init(applicationContext) } catch (e: Exception) { }
        val conditionsOk = !autoOn || autoConditionsOk()
        if (autoOn && !conditionsOk) dataStore.appendLog("Auto-download is waiting for Wi-Fi / charging.")
        val followSeen = if (followOn) dataStore.getFollowSeen() else emptySet()
        val haveKeys = DownloadCenter.videos.value.mapNotNull { TitleParser.episodeKey(it.title) }.toMutableSet()

        var started = 0
        var foreground = false
        for (id in toCheck) {
            try {
                val meta = toshoApi.fetchMeta(id) ?: continue

                // Followed shows: tell the user once, whatever happens to the download.
                if (followOn && id !in followSeen &&
                    ReleaseNotifier.normName(TitleParser.showName(meta.title)) in followed &&
                    meta.status.lowercase() !in BAD_STATUSES
                ) {
                    Notices.followedEpisode(applicationContext, id, TitleParser.showName(meta.title), meta.title, meta.size)
                    dataStore.markFollowSeen(id)
                }

                if (!autoOn) {
                    dataStore.markAutoSeen(id)
                    continue
                }

                val titleKey = ReleaseNotifier.normName(meta.title)
                val matchTitle = titles.any { titleKey.contains(it) }
                val matchRipper = rippers.any { it == ReleaseNotifier.normName(meta.uploader) }
                val matches = if (both && titles.isNotEmpty() && rippers.isNotEmpty()) matchTitle && matchRipper
                else matchTitle || matchRipper
                var ok = matches && meta.status.lowercase() !in BAD_STATUSES
                if (ok && quality.isNotBlank()) {
                    val res = TitleParser.parse(meta.title, "").tags
                        .firstOrNull { it.kind == TagKind.RESOLUTION }?.text?.trimStart('#').orEmpty()
                    ok = res.equals(quality, true) || (quality == "2160p" && res.equals("4K", true))
                }
                val epKey = TitleParser.episodeKey(meta.title)
                if (ok && skipDup && epKey != null && epKey in haveKeys) {
                    dataStore.appendLog("Skipped (already have this episode): " + meta.title.take(40))
                    ok = false
                }
                if (!ok) {
                    dataStore.markAutoSeen(id)
                    continue
                }

                val firstSeen = pending[id]
                if (!conditionsOk) {
                    if (firstSeen == null) dataStore.addAutoPending(id)
                    continue
                }
                if (firstSeen != null && System.currentTimeMillis() - firstSeen > PENDING_TTL_MS) {
                    dataStore.markAutoSeen(id)
                    dataStore.appendLog("Auto-download gave up waiting for Gofile (#" + id + ")")
                    continue
                }
                val page = toshoApi.fetchPage(meta.postUrl) ?: continue
                when (page) {
                    is PageResult.NotCached -> dataStore.markAutoSeen(id)
                    is PageResult.NotReady -> if (firstSeen == null) dataStore.addAutoPending(id)
                    is PageResult.Links -> {
                        if (!foreground) {
                            try { setForeground(createForegroundInfo()) } catch (e: Exception) { }
                            foreground = true
                        }
                        DownloadCenter.start(id, meta.title, page.links.map { it.url }, notifyDone = true)
                        dataStore.markAutoSeen(id)
                        if (epKey != null) haveKeys.add(epKey)
                        started++
                        dataStore.appendLog("Auto-download: " + meta.title.take(42))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dataStore.appendLog("Watcher error on #" + id + ": " + (e.localizedMessage ?: "Network issue"))
            }
            delay(350)
        }

        // Stay alive (with the notification) until the downloads finish.
        if (started > 0) {
            delay(3000)
            withTimeoutOrNull(3L * 60L * 60L * 1000L) {
                while (DownloadCenter.active.value.keys.any { !it.startsWith("web:") }) delay(2000)
            }
        }
    }

    private suspend fun runScan(manual: Boolean): Result {
        val token = dataStore.botTokenFlow.first()
        val chatId = dataStore.chatIdFlow.first()

        // Telegram posting needs the credentials, and (for the repeating checks) the bot switched on.
        val canPost = token.isNotBlank() && chatId.isNotBlank() && (manual || dataStore.isRunningFlow.first())
        val notifyOn = dataStore.notificationsActive()

        if (!canPost && !notifyOn) {
            dataStore.appendLog("Missing Bot Token or Chat ID.")
            return Result.failure()
        }

        try {
            setForeground(createForegroundInfo())
        } catch (e: Exception) {
            // Android may refuse a foreground start from the background; scan anyway.
        }

        try {
            val blocked = dataStore.getBlockedUploaders()
            val handled = (dataStore.getPostedIds() + dataStore.getIgnoredIds()).toMutableSet()
            val watch = dataStore.watchUploadersFlow.first().map { ReleaseNotifier.normName(it) }.toSet()
            val notified = dataStore.getNotifiedIds().toMutableSet()
            // Without Telegram posting, "notified" doubles as "already looked at".
            if (!canPost) handled.addAll(notified)
            var notifyCount = 0

            suspend fun maybeNotify(meta: ToshoMeta) {
                if (!notifyOn || notified.contains(meta.id)) return
                if (ReleaseNotifier.normName(meta.uploader) !in watch) return
                if (notifyCount >= MAX_NOTIFY_PER_SCAN) return
                if (ReleaseNotifier.show(applicationContext, meta.id, meta.uploader, meta.title, meta.size)) {
                    notifyCount++
                    dataStore.appendLog("Notified: " + meta.title.take(42))
                }
                dataStore.markNotified(meta.id)
                notified.add(meta.id)
            }
            val postedLinks = dataStore.getPostedLinkUrls().toMutableSet()
            val pending = dataStore.getPendingEntries()

            val intervalHours = dataStore.scanIntervalHoursFlow.first()
            // First ever scan: only the newest page, so old releases are not flooded into the chat.
            val latestIds = if (handled.isEmpty()) {
                toshoApi.fetchLatestFeedIds()
            } else {
                toshoApi.fetchNewFeedIds(handled, ScanSchedule.pagesFor(intervalHours))
            }
            val toCheck = (pending.keys + latestIds)
                .filterNot { handled.contains(it) }
                .distinct()
                .sortedBy { it.toLongOrNull() ?: Long.MAX_VALUE }
                .takeLast(MAX_PER_SCAN)

            var sentCount = 0
            for (id in toCheck) {
                try {
                    val firstSeen = pending[id]
                    if (firstSeen != null && System.currentTimeMillis() - firstSeen > PENDING_TTL_MS) {
                        dataStore.markIgnored(id)
                        handled.add(id)
                        dataStore.appendLog("Gave up waiting for GoFile (#" + id + ")")
                        continue
                    }

                    val meta = toshoApi.fetchMeta(id) ?: continue

                    if (!canPost) {
                        // Notification-only scan: tell about watched uploaders, never touch Telegram state.
                        if (meta.status.lowercase() !in BAD_STATUSES) maybeNotify(meta)
                        dataStore.markNotified(id)
                        notified.add(id)
                        handled.add(id)
                        continue
                    }

                    if (blocked.any { it.equals(meta.uploader, ignoreCase = true) }) {
                        dataStore.markIgnored(id)
                        handled.add(id)
                        dataStore.appendLog("Skipped blocked uploader [" + meta.uploader + "] (#" + id + ")")
                        continue
                    }

                    if (meta.status.lowercase() in BAD_STATUSES) {
                        dataStore.markIgnored(id)
                        handled.add(id)
                        dataStore.appendLog("Skipped, not cached (#" + id + ")")
                        continue
                    }

                    maybeNotify(meta)

                    val page = toshoApi.fetchPage(meta.postUrl) ?: continue

                    when (page) {
                        is PageResult.NotCached -> {
                            dataStore.markIgnored(id)
                            handled.add(id)
                            dataStore.appendLog("Skipped, not cached (#" + id + ")")
                        }

                        is PageResult.NotReady -> {
                            if (firstSeen == null) dataStore.addPending(id)
                        }

                        is PageResult.Links -> {
                            val urls = page.links.map { it.url }
                            if (urls.all { postedLinks.contains(it) }) {
                                dataStore.markIgnored(id)
                                handled.add(id)
                                dataStore.appendLog("Skipped duplicate link (#" + id + ")")
                                continue
                            }

                            val items = page.links.mapIndexed { index, link ->
                                val fileName = page.files.firstOrNull { it.url == link.url }?.name
                                val name = if (!fileName.isNullOrBlank()) {
                                    fileName
                                } else if (link.label.isNotBlank()) {
                                    link.label
                                } else if (page.links.size == 1) {
                                    meta.title
                                } else {
                                    "File " + (index + 1)
                                }
                                GoFileItem(fileName = name, url = link.url)
                            }

                            val release = ToshoRelease(
                                id = id,
                                title = meta.title,
                                uploader = meta.uploader,
                                postUrl = meta.postUrl,
                                gofileLinks = items,
                                nyaaUrl = meta.nyaaUrl,
                                size = meta.size
                            )

                            val ok = telegramApi.sendRelease(token, chatId, release)
                            if (ok) {
                                // Save immediately, before anything else can fail.
                                dataStore.markPosted(id, urls)
                                handled.add(id)
                                postedLinks.addAll(urls)
                                sentCount++
                                dataStore.appendLog("Posted: " + meta.title.take(42))
                                delay(1100)
                            } else {
                                dataStore.appendLog("Telegram rejected the message. Check token / chat ID.")
                                break
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    dataStore.appendLog("Error on #" + id + ": " + (e.localizedMessage ?: "Network issue"))
                }
                delay(350)
            }

            if (sentCount == 0) {
                val waiting = dataStore.getPendingEntries().size
                dataStore.appendLog("Scan complete. " + waiting + " releases waiting for GoFile.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dataStore.appendLog("Error: " + (e.localizedMessage ?: "Network issue"))
        }

        return Result.success()
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val channelId = "tosho_scanner_channel"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            channelId,
            "Tosho Drops Scanner",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setContentTitle("Tosho Drops is active")
            .setContentText("Scanning AnimeTosho for GoFile DDLs...")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(1001, notification)
        }
    }

    companion object {
        private const val CHAIN_NAME = "ToshoScanChain"
        private const val OLD_PERIODIC_NAME = "ToshoPeriodicScan"
        private const val SCAN_NOW_NAME = "ToshoScanNow"
        private const val KEY_MANUAL = "manual"

        /** Gives up on a release whose GoFile link never appeared after this long. */
        private const val PENDING_TTL_MS = 12L * 60L * 60L * 1000L
        private const val MAX_PER_SCAN = 200
        private const val MAX_NOTIFY_PER_SCAN = 8
        private val BAD_STATUSES = setOf("skipped", "failed", "broken")

        /** Shared by every worker in this app, so scans never overlap. */
        private val scanMutex = Mutex()

        private val networkOnly = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        /** Bot switched on: plan the repeating checks and run one now. */
        suspend fun schedule(context: Context, dataStore: DataStoreManager) {
            WorkManager.getInstance(context).cancelUniqueWork(OLD_PERIODIC_NAME)
            enqueueChain(context, dataStore, ExistingWorkPolicy.REPLACE)
            runImmediateScan(context, manual = false)
        }

        /** Interval or posting hours changed (or a scan just finished): restart the countdown. */
        suspend fun scheduleNext(context: Context, dataStore: DataStoreManager) {
            enqueueChain(context, dataStore, ExistingWorkPolicy.REPLACE)
        }

        /** Alerts or the bot were switched: keep the checks running only while something needs them. */
        suspend fun refreshSchedule(context: Context, dataStore: DataStoreManager) {
            if (dataStore.scansNeeded()) {
                WorkManager.getInstance(context).cancelUniqueWork(OLD_PERIODIC_NAME)
                enqueueChain(context, dataStore, ExistingWorkPolicy.KEEP)
            } else {
                cancel(context)
            }
        }

        /** App opened: make sure a check is planned if the bot is on, without resetting it. */
        suspend fun ensureScheduled(context: Context, dataStore: DataStoreManager) {
            if (!dataStore.scansNeeded()) return
            WorkManager.getInstance(context).cancelUniqueWork(OLD_PERIODIC_NAME)
            enqueueChain(context, dataStore, ExistingWorkPolicy.KEEP)
        }

        private suspend fun enqueueChain(
            context: Context,
            dataStore: DataStoreManager,
            policy: ExistingWorkPolicy
        ) {
            val hours = dataStore.scanIntervalHoursFlow.first()
            val window = dataStore.postWindowFlow.first()
            val delayMs = ScanSchedule.nextDelayMs(System.currentTimeMillis(), hours, window)
            val request = OneTimeWorkRequestBuilder<ToshoScanWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(networkOnly)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(CHAIN_NAME, policy, request)
        }

        /** "Scan Now" (manual = true) ignores the posting hours. */
        fun runImmediateScan(context: Context, manual: Boolean = true) {
            val oneTime = OneTimeWorkRequestBuilder<ToshoScanWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf(KEY_MANUAL to manual))
                .build()
            // KEEP: tapping "Scan Now" repeatedly will not stack up extra scans.
            WorkManager.getInstance(context).enqueueUniqueWork(
                SCAN_NOW_NAME,
                ExistingWorkPolicy.KEEP,
                oneTime
            )
        }

        fun cancel(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(CHAIN_NAME)
            wm.cancelUniqueWork(OLD_PERIODIC_NAME)
            wm.cancelUniqueWork(SCAN_NOW_NAME)
        }
    }
}
