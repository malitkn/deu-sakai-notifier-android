package tr.edu.deu.sakainotifier.worker

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tr.edu.deu.sakainotifier.data.api.DebisClient
import tr.edu.deu.sakainotifier.data.api.DeuWebmailClient
import tr.edu.deu.sakainotifier.data.api.ObsCaptchaRequiredException
import tr.edu.deu.sakainotifier.data.api.SakaiApiClient
import tr.edu.deu.sakainotifier.data.api.SakaiAuthException
import tr.edu.deu.sakainotifier.data.api.WebmailAuthException
import tr.edu.deu.sakainotifier.data.storage.DebisGradeStateManager
import tr.edu.deu.sakainotifier.data.storage.NotificationStateManager
import tr.edu.deu.sakainotifier.data.storage.SecurePreferencesManager
import tr.edu.deu.sakainotifier.notification.NotificationHelper
import tr.edu.deu.sakainotifier.widget.DeuSummaryWidgetProvider
import java.io.IOException

/**
 * Coordinates all background and manual syncs behind a single Mutex and
 * a persistent 15-minute debounce window to prevent concurrent/duplicate
 * network races between AlarmManager, WorkManager, and UI refreshes.
 */
object SyncCoordinator {

    private const val PREFS_NAME = "deu_sakai_sync_coordinator"
    private const val KEY_LAST_BG_SYNC_EPOCH_MS = "key_last_background_sync_epoch_ms"
    const val DEBOUNCE_WINDOW_MS = 15 * 60 * 1000L // 15 minutes

    private val syncMutex = Mutex()

    data class SyncOutcome(
        val executed: Boolean,
        val anyNetworkFailure: Boolean,
        val newSakaiCount: Int = 0,
        val newMailCount: Int = 0,
        val newGradeCount: Int = 0
    )

    fun getLastBackgroundSyncEpochMs(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_LAST_BG_SYNC_EPOCH_MS, 0L)
    }

    private fun setLastBackgroundSyncEpochMs(context: Context, epochMs: Long) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_LAST_BG_SYNC_EPOCH_MS, epochMs).apply()
    }

    /**
     * Executes a synchronized poll across Sakai, Webmail, and OBS/DEBİS grades.
     *
     * @param isManual If true, bypasses the 15-minute background debounce and quiet-hours guard.
     */
    suspend fun syncAll(context: Context, isManual: Boolean = false): SyncOutcome = syncMutex.withLock {
        val appContext = context.applicationContext
        val securePrefs = SecurePreferencesManager(appContext)
        val stateManager = NotificationStateManager(appContext)
        val gradeStateManager = DebisGradeStateManager(appContext)

        val checkSakai = securePrefs.isMonitoringActive
        val checkMail = securePrefs.isMailMonitoringActive
        val checkGrades = gradeStateManager.isGradeMonitoringActive()

        if ((!checkSakai && !checkMail && !checkGrades) || !securePrefs.hasCredentials()) {
            return@withLock SyncOutcome(executed = false, anyNetworkFailure = false)
        }

        val accounts = securePrefs.getAccounts()
        if (accounts.isEmpty()) {
            return@withLock SyncOutcome(executed = false, anyNetworkFailure = false)
        }

        if (!isManual) {
            if (securePrefs.isInQuietHours()) {
                return@withLock SyncOutcome(executed = false, anyNetworkFailure = false)
            }
            val now = System.currentTimeMillis()
            val lastSync = getLastBackgroundSyncEpochMs(appContext)
            if (lastSync > 0L && (now - lastSync) < DEBOUNCE_WINDOW_MS) {
                return@withLock SyncOutcome(executed = false, anyNetworkFailure = false)
            }
        }

        val apiClient = SakaiApiClient()
        val webmailClient = DeuWebmailClient()
        val debisClient = DebisClient()

        var anyNetworkFailure = false
        var newSakaiCount = 0
        var newMailCount = 0
        var newGradeCount = 0

        for ((index, account) in accounts.withIndex()) {
            if (index > 0) {
                // Anti-throttle cooldown to prevent Roundcube brute-force lockout & WAF rate limits
                delay(1500)
            }
            stateManager.checkAccountSwitch(account.username)
            apiClient.invalidateSession()
            webmailClient.invalidateSession()

            // 1. Poll Sakai Announcements
            if (checkSakai) {
                try {
                    val cachedSakaiSession = securePrefs.getSakaiSession(account.username)
                    val fetchResult = apiClient.fetchNotifications(
                        username = account.username,
                        password = account.password,
                        cachedSession = cachedSakaiSession,
                        onSessionUpdated = { newSession ->
                            securePrefs.saveSakaiSession(account.username, newSession)
                        }
                    )
                    if (fetchResult.isSuccess) {
                        securePrefs.clearAuthFailureNotified(account.username, "Sakai")
                        val allNotifications = fetchResult.getOrDefault(emptyList())
                        val tagged = allNotifications.map { it.copy(accountUsername = account.username) }
                        val newNotifications = stateManager.filterNewNotifications(tagged)

                        if (newNotifications.isNotEmpty()) {
                            newSakaiCount += newNotifications.size
                            for (notif in newNotifications) {
                                NotificationHelper.showNotification(appContext, notif, account.username)
                            }
                            stateManager.markProcessed(newNotifications)
                        }
                    } else {
                        val ex = fetchResult.exceptionOrNull()
                        if (ex is SakaiAuthException) {
                            securePrefs.saveSakaiSession(account.username, null)
                            if (securePrefs.shouldNotifyAuthFailure(account.username, "Sakai")) {
                                NotificationHelper.showAuthFailureNotification(
                                    appContext,
                                    "Sakai LMS",
                                    account.username,
                                    ex.message ?: "Sakai giriş bilgileri geçersiz."
                                )
                            }
                        } else if (ex is IOException) {
                            anyNetworkFailure = true
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    if (e is IOException) {
                        anyNetworkFailure = true
                    }
                }
            }

            // 2. Poll Student Webmail (Only if emailAddress is configured)
            if (checkMail && !account.emailAddress.isNullOrBlank()) {
                try {
                    val mailResult = webmailClient.fetchUnreadEmails(
                        email = account.emailAddress,
                        pass = account.password,
                        studentUsername = account.username
                    )

                    if (mailResult.isSuccess) {
                        securePrefs.clearAuthFailureNotified(account.username, "Webmail")
                        val unreadMails = mailResult.getOrDefault(emptyList())
                        val newMails = stateManager.filterNewEmailNotifications(unreadMails)

                        if (newMails.isNotEmpty()) {
                            newMailCount += newMails.size
                            NotificationHelper.showEmailNotifications(appContext, newMails, account.username)
                            stateManager.markProcessed(newMails)
                        }
                    } else {
                        val ex = mailResult.exceptionOrNull()
                        if (ex is WebmailAuthException) {
                            if (securePrefs.shouldNotifyAuthFailure(account.username, "Webmail")) {
                                NotificationHelper.showAuthFailureNotification(
                                    appContext,
                                    "Webmail",
                                    account.username,
                                    ex.message ?: "Öğrenci e-posta giriş bilgileri geçersiz."
                                )
                            }
                        } else if (ex is IOException) {
                            anyNetworkFailure = true
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    if (e is IOException) {
                        anyNetworkFailure = true
                    }
                }
            }

            // 3. Poll OBS / DEBİS Grades automatically (no CAPTCHA required)
            val canLoginToObs = !account.emailAddress.isNullOrBlank() || account.shortUsername.any { !it.isDigit() }
            if (checkGrades && canLoginToObs) {
                try {
                    val cachedCookie = securePrefs.getObsSessionCookie(account.username)
                        ?: gradeStateManager.getSessionCookie(account.username)?.also { legacyCookie ->
                            // Migrate legacy plaintext cookie into EncryptedSharedPreferences
                            securePrefs.saveObsSessionCookie(account.username, legacyCookie)
                            gradeStateManager.saveSessionCookie(account.username, null)
                        }
                    val debisRes = debisClient.fetchAllCurrentTermGrades(account, cachedCookie)
                    if (debisRes.isSuccess) {
                        securePrefs.clearAuthFailureNotified(account.username, "OBS")
                        val (activeCookie, freshGrades) = debisRes.getOrThrow()
                        securePrefs.saveObsSessionCookie(account.username, activeCookie)

                        if (freshGrades.isNotEmpty()) {
                            if (gradeStateManager.isFirstGradeBoot(account.username) ||
                                gradeStateManager.getSavedGrades(account.username).isEmpty()
                            ) {
                                gradeStateManager.saveGradeSnapshot(account.username, freshGrades)
                                gradeStateManager.setFirstGradeBootCompleted(account.username)
                            } else {
                                val differences = gradeStateManager.detectDifferences(account.username, freshGrades)
                                newGradeCount += differences.size
                                for (diff in differences) {
                                    NotificationHelper.showGradeNotification(appContext, diff, account.username)
                                }
                            }
                        }
                    } else {
                        when (val ex = debisRes.exceptionOrNull()) {
                            is ObsCaptchaRequiredException -> {
                                // OBS requires visual CAPTCHA; clear stale cookie and avoid false credential alerts or WorkManager retries
                                securePrefs.saveObsSessionCookie(account.username, null)
                                securePrefs.clearAuthFailureNotified(account.username, "OBS")
                            }
                            is IllegalArgumentException -> {
                                securePrefs.saveObsSessionCookie(account.username, null)
                                if (securePrefs.shouldNotifyAuthFailure(account.username, "OBS")) {
                                    NotificationHelper.showAuthFailureNotification(
                                        appContext,
                                        "OBS / DEBİS",
                                        account.username,
                                        ex.message ?: "OBS giriş bilgileri geçersiz."
                                    )
                                }
                            }
                            is IOException -> {
                                anyNetworkFailure = true
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    if (e is IOException) {
                        anyNetworkFailure = true
                    }
                }
            }
        }

        val completedAt = System.currentTimeMillis()
        securePrefs.lastCheckTimestamp = completedAt
        setLastBackgroundSyncEpochMs(appContext, completedAt)
        try {
            DeuSummaryWidgetProvider.updateAllWidgets(appContext)
        } catch (_: Exception) {
        }

        SyncOutcome(
            executed = true,
            anyNetworkFailure = anyNetworkFailure,
            newSakaiCount = newSakaiCount,
            newMailCount = newMailCount,
            newGradeCount = newGradeCount
        )
    }
}
