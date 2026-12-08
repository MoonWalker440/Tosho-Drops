package com.tosho.gofilebot

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Daily job: deletes downloads older than the user's auto-delete setting. */
class CleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            DownloadCenter.init(applicationContext)
            DownloadCenter.cleanupExpired()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
