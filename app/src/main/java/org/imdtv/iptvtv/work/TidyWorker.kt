package org.imdtv.iptvtv.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.saved.Tidy
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.DriveSave
import org.imdtv.iptvtv.data.settings.WhenOld
import java.util.concurrent.TimeUnit

/** Runs [Tidy]: saved files to Google Drive, and what a month does to them. */
class TidyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = coroutineScope {
        val tidy = (applicationContext as IptvApp).container.tidy
        val tell = launch { tidy.doing.collect { d -> if (d != null) runCatching { setForeground(info(d)) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it } } }
        val later = one.withLock { try { tidy.run() } finally { tell.cancel() } }
        if (later) Result.retry() else Result.success()
    }
    override suspend fun getForegroundInfo(): ForegroundInfo = info(null)

    private fun info(d: Tidy.Doing?): ForegroundInfo {
        val c = applicationContext
        if (Build.VERSION.SDK_INT >= 26) c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.tidy_channel), NotificationManager.IMPORTANCE_LOW))
        @Suppress("DEPRECATION") val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CHANNEL) else Notification.Builder(c)).setSmallIcon(R.drawable.ic_download).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle(c.getString(if (d?.step == Tidy.Step.SHRINK) R.string.tidy_shrinking else R.string.tidy_uploading)).apply { if (d != null) { setContentText(d.title); setProgress(100, d.percent, false) } }.build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(ID, n)
    }

    companion object {
        private const val CHANNEL = "tidy"
        private const val ID = 5 // DownloadWorker uses 4
        /** The daily one and one started by a new file never work on the same file at once. */
        private val one = kotlinx.coroutines.sync.Mutex()
        private suspend inline fun <T> kotlinx.coroutines.sync.Mutex.withLock(f: () -> T): T { lock(); try { return f() } finally { unlock() } }

        /** After a recording or download, a changed setting, and when the app starts. Nothing chosen: nothing runs. */
        fun start(context: Context, s: AppSettings) {
            val wm = WorkManager.getInstance(context)
            if (s.driveSave == DriveSave.OFF && s.whenOld == WhenOld.KEEP) { wm.cancelUniqueWork("tidy"); wm.cancelUniqueWork("tidy-daily"); return }
            // Large files: over Wi-Fi only if downloads are.
            val rules = Constraints.Builder().setRequiredNetworkType(if (s.driveSave == DriveSave.OFF) NetworkType.NOT_REQUIRED else if (s.downloadWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build()
            wm.enqueueUniqueWork("tidy", ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<TidyWorker>().setConstraints(rules).setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES).build())
            wm.enqueueUniquePeriodicWork("tidy-daily", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<TidyWorker>(12, TimeUnit.HOURS).setConstraints(rules).build())
        }
    }
}
