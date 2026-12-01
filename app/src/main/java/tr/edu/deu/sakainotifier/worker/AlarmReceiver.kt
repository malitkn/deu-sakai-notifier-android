package tr.edu.deu.sakainotifier.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import tr.edu.deu.sakainotifier.data.storage.DebisGradeStateManager
import tr.edu.deu.sakainotifier.data.storage.SecurePreferencesManager

/**
 * BroadcastReceiver triggered by AlarmManager exact RTC alarms.
 * Immediately hands off network work to an expedited WorkManager job
 * (via SyncCoordinator) and reschedules the next exact alarm without
 * performing HTTP calls inside goAsync().
 */
class AlarmReceiver : BroadcastReceiver() {

    companion object {
        const val EXPEDITED_SYNC_WORK_NAME = "deu_sakai_expedited_sync"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val securePrefs = SecurePreferencesManager(context)
        val gradeStateManager = DebisGradeStateManager(context)
        val checkSakai = securePrefs.isMonitoringActive
        val checkMail = securePrefs.isMailMonitoringActive
        val checkGrades = gradeStateManager.isGradeMonitoringActive()

        // If user stopped tracking or no accounts exist, do not poll and do not reschedule
        if ((!checkSakai && !checkMail && !checkGrades) || !securePrefs.hasCredentials()) {
            AlarmScheduler.cancel(context)
            return
        }

        if (!securePrefs.isInQuietHours()) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val expeditedSyncRequest = OneTimeWorkRequestBuilder<SakaiNotificationWorker>()
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                EXPEDITED_SYNC_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                expeditedSyncRequest
            )
        }

        // Chain the next exact alarm so monitoring continues uninterrupted
        AlarmScheduler.scheduleNext(context, securePrefs.pollIntervalMinutes)
    }
}
