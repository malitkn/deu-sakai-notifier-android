package tr.edu.deu.sakainotifier.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import tr.edu.deu.sakainotifier.MainActivity
import tr.edu.deu.sakainotifier.R
import tr.edu.deu.sakainotifier.data.storage.DebisGradeStateManager
import tr.edu.deu.sakainotifier.data.storage.NotificationStateManager
import tr.edu.deu.sakainotifier.data.storage.SecurePreferencesManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DeuSummaryWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun updateAllWidgets(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, DeuSummaryWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isNotEmpty()) {
                for (id in ids) {
                    updateWidget(appContext, manager, id)
                }
            }
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_deu_summary)

            val securePrefs = SecurePreferencesManager(context)
            val gradeStateManager = DebisGradeStateManager(context)
            val stateManager = NotificationStateManager(context)

            val isActive = securePrefs.isMonitoringActive ||
                securePrefs.isMailMonitoringActive ||
                gradeStateManager.isGradeMonitoringActive()

            val statusText = when {
                isActive && securePrefs.isInQuietHours() -> "🌙 Gece Modu"
                isActive -> "● Aktif"
                else -> "○ Durduruldu"
            }
            views.setTextViewText(R.id.widget_status, statusText)

            val lastCheck = securePrefs.lastCheckTimestamp
            val lastSyncText = if (lastCheck > 0L) {
                val timeStr = SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date(lastCheck))
                "Son kontrol: $timeStr"
            } else {
                "Son kontrol: Henüz yok"
            }
            views.setTextViewText(R.id.widget_last_sync, lastSyncText)

            val accountUsernames = securePrefs.getAccounts().map { it.username }
            val recent = if (accountUsernames.isNotEmpty()) {
                stateManager.getAllRecentNotifications(accountUsernames)
            } else {
                emptyList()
            }

            val first = recent.getOrNull(0)
            val second = recent.getOrNull(1)

            if (first != null) {
                val prefix = if (first.isEmail) "✉️ " else "📢 "
                views.setTextViewText(R.id.widget_latest_item_1, "$prefix${first.title}")
            } else {
                views.setTextViewText(R.id.widget_latest_item_1, "Yeni duyuru bekleniyor")
            }

            if (second != null) {
                val prefix = if (second.isEmail) "✉️ " else "📢 "
                views.setTextViewText(R.id.widget_latest_item_2, "$prefix${second.title}")
                views.setViewVisibility(R.id.widget_latest_item_2, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_latest_item_2, View.GONE)
            }

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
