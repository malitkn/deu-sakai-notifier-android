package tr.edu.deu.sakainotifier.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tr.edu.deu.sakainotifier.notification.NotificationHelper

class SakaiNotificationWorker(
    private val context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        NotificationHelper.createNotificationChannel(context)
        val notification = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_ID_SAKAI)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("DEU Sakai Notifier")
            .setContentText("Duyurular ve notlar senkronize ediliyor...")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val outcome = SyncCoordinator.syncAll(context, isManual = false)
        if (outcome.anyNetworkFailure) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    companion object {
        private const val FOREGROUND_NOTIFICATION_ID = 9001
    }
}
