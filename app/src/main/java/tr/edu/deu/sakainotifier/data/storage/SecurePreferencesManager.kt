package tr.edu.deu.sakainotifier.data.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import org.json.JSONArray
import java.security.KeyStore
import java.util.Calendar
import tr.edu.deu.sakainotifier.data.api.SakaiSession
import tr.edu.deu.sakainotifier.data.model.SakaiAccount

class SecurePreferencesManager(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    private fun createEncryptedPrefs(appContext: Context): SharedPreferences {
        return try {
            buildEncryptedPrefs(appContext)
        } catch (e: Exception) {
            // Never fall back to plaintext SharedPreferences (e.g. on AEADBadTagException after restore).
            // Wipe corrupted encrypted prefs + AndroidKeyStore master key and recreate cleanly.
            wipeCorruptedEncryptedPrefs(appContext)
            buildEncryptedPrefs(appContext)
        }
    }

    private fun buildEncryptedPrefs(appContext: Context): SharedPreferences {
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        return EncryptedSharedPreferences.create(
            PREFS_FILE_NAME,
            masterKeyAlias,
            appContext,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun wipeCorruptedEncryptedPrefs(appContext: Context) {
        try {
            appContext.deleteSharedPreferences(PREFS_FILE_NAME)
        } catch (_: Exception) {
        }
        try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore")
            keyStore.load(null)
            val alias = MasterKeys.AES256_GCM_SPEC.keystoreAlias
            if (keyStore.containsAlias(alias)) {
                keyStore.deleteEntry(alias)
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val PREFS_FILE_NAME = "deu_sakai_secure_prefs"
        private const val KEY_USERNAME = "key_username"
        private const val KEY_PASSWORD = "key_password"
        private const val KEY_ACCOUNTS_JSON = "key_accounts_json"
        private const val KEY_POLL_INTERVAL = "key_poll_interval_minutes"
        private const val KEY_MONITORING_ACTIVE = "key_monitoring_active"
        private const val KEY_MAIL_MONITORING_ACTIVE = "key_mail_monitoring_active"
        private const val KEY_LAST_CHECK_TIME = "key_last_check_timestamp"
        private const val KEY_NIGHT_QUIET_HOURS = "key_night_quiet_hours_enabled"
        private const val KEY_SAKAI_SESSION_ID_PREFIX = "key_sakai_session_id_"
        private const val KEY_SAKAI_AFFINITY_PREFIX = "key_sakai_affinity_"
        private const val KEY_OBS_PHPSESSID_PREFIX = "key_obs_phpsessid_"
        private const val KEY_AUTH_FAIL_NOTIFY_PREFIX = "key_auth_fail_notify_"
        private const val KEY_AUTH_FAIL_COUNT_PREFIX = "key_auth_fail_count_"
        private const val AUTH_FAIL_COOLDOWN_MS = 12 * 60 * 60 * 1000L // 12 hours
        const val AUTH_FAIL_CONSECUTIVE_THRESHOLD = 2

        // ENFORCED ARCHITECTURAL MINIMUM: 20 Minutes, MAXIMUM: 24 Hours (1440 Minutes)
        const val MIN_POLL_INTERVAL_MINUTES = 20
        const val MAX_POLL_INTERVAL_MINUTES = 24 * 60
        const val DEFAULT_POLL_INTERVAL_MINUTES = 20
        const val DEFAULT_NIGHT_QUIET_HOURS = true
    }

    var username: String
        get() = prefs.getString(KEY_USERNAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_USERNAME, value.trim()).apply()

    var password: String
        get() = prefs.getString(KEY_PASSWORD, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PASSWORD, value).apply()

    var pollIntervalMinutes: Int
        get() {
            val saved = prefs.getInt(KEY_POLL_INTERVAL, DEFAULT_POLL_INTERVAL_MINUTES)
            // Enforce [20 minutes, 24 hours] bounds under all circumstances
            return saved.coerceIn(MIN_POLL_INTERVAL_MINUTES, MAX_POLL_INTERVAL_MINUTES)
        }
        set(value) {
            val validated = value.coerceIn(MIN_POLL_INTERVAL_MINUTES, MAX_POLL_INTERVAL_MINUTES)
            prefs.edit().putInt(KEY_POLL_INTERVAL, validated).apply()
        }

    var isMonitoringActive: Boolean
        get() = prefs.getBoolean(KEY_MONITORING_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_MONITORING_ACTIVE, value).apply()

    var isMailMonitoringActive: Boolean
        get() = prefs.getBoolean(KEY_MAIL_MONITORING_ACTIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_MAIL_MONITORING_ACTIVE, value).apply()

    var lastCheckTimestamp: Long
        get() = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_CHECK_TIME, value).apply()

    var isNightQuietHoursEnabled: Boolean
        get() = prefs.getBoolean(KEY_NIGHT_QUIET_HOURS, DEFAULT_NIGHT_QUIET_HOURS)
        set(value) = prefs.edit().putBoolean(KEY_NIGHT_QUIET_HOURS, value).apply()

    /**
     * Checks if the given timestamp (or current time) falls into the 00:00 - 05:00 quiet hours window.
     * When quiet hours are active, background network requests are skipped to save battery and network.
     */
    fun isInQuietHours(timeMillis: Long = System.currentTimeMillis()): Boolean {
        if (!isNightQuietHoursEnabled) return false
        val cal = Calendar.getInstance().apply { timeInMillis = timeMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        // 00:00:00 to 04:59:59 (hours 0, 1, 2, 3, 4)
        return hour in 0..4
    }

    /**
     * Calculates the exact epoch millis for the next 05:00:00 AM wake-up time.
     * If the given timestamp is currently within 00:00 - 04:59:59, advances to 05:00:00 AM of the same day.
     */
    fun getNextQuietHoursEndMillis(referenceMillis: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = referenceMillis
            val hour = get(Calendar.HOUR_OF_DAY)
            if (hour in 0..4) {
                set(Calendar.HOUR_OF_DAY, 5)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            } else {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 5)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
        }
        return cal.timeInMillis
    }

    fun getAccounts(): List<SakaiAccount> {
        val raw = prefs.getString(KEY_ACCOUNTS_JSON, null)
        val list = mutableListOf<SakaiAccount>()
        if (!raw.isNullOrBlank()) {
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val acc = SakaiAccount.fromJson(obj)
                    if (acc.username.isNotBlank() && acc.password.isNotBlank()) {
                        list.add(acc)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        // Fallback to legacy single username/password if accounts list is empty
        if (list.isEmpty() && username.isNotBlank() && password.isNotBlank()) {
            list.add(SakaiAccount(username, password))
        }
        return list
    }

    fun saveAccount(account: SakaiAccount) {
        val current = getAccounts().toMutableList()
        val index = current.indexOfFirst { it.username.equals(account.username, ignoreCase = true) }
        if (index >= 0) {
            current[index] = account
        } else {
            current.add(account)
        }
        saveAccounts(current)
        // Keep active credentials in legacy fields for backward compatibility
        username = account.username
        password = account.password
    }

    fun removeAccount(usernameToRemove: String) {
        val current = getAccounts().toMutableList()
        current.removeAll { it.username.equals(usernameToRemove.trim(), ignoreCase = true) }
        saveAccounts(current)
        clearSessionCookies(usernameToRemove)
        if (current.isNotEmpty()) {
            username = current.first().username
            password = current.first().password
        } else {
            clearCredentials()
        }
    }

    private fun normalizeSessionUserKey(username: String): String {
        return username.trim().lowercase().substringBefore("@")
    }

    fun getSakaiSession(username: String): SakaiSession? {
        val suffix = normalizeSessionUserKey(username)
        if (suffix.isBlank()) return null
        val sessionId = prefs.getString("$KEY_SAKAI_SESSION_ID_PREFIX$suffix", null)
            ?.takeIf { it.isNotBlank() } ?: return null
        val affinity = prefs.getString("$KEY_SAKAI_AFFINITY_PREFIX$suffix", null)
            ?.takeIf { it.isNotBlank() }
        return SakaiSession(sakai2SessionId = sessionId, sakaiAffinity = affinity)
    }

    fun saveSakaiSession(username: String, session: SakaiSession?) {
        val suffix = normalizeSessionUserKey(username)
        if (suffix.isBlank()) return
        val editor = prefs.edit()
        if (session != null && session.sakai2SessionId.isNotBlank()) {
            editor.putString("$KEY_SAKAI_SESSION_ID_PREFIX$suffix", session.sakai2SessionId)
            if (!session.sakaiAffinity.isNullOrBlank()) {
                editor.putString("$KEY_SAKAI_AFFINITY_PREFIX$suffix", session.sakaiAffinity)
            } else {
                editor.remove("$KEY_SAKAI_AFFINITY_PREFIX$suffix")
            }
        } else {
            editor.remove("$KEY_SAKAI_SESSION_ID_PREFIX$suffix")
            editor.remove("$KEY_SAKAI_AFFINITY_PREFIX$suffix")
        }
        editor.apply()
    }

    fun getObsSessionCookie(username: String): String? {
        val suffix = normalizeSessionUserKey(username)
        if (suffix.isBlank()) return null
        return prefs.getString("$KEY_OBS_PHPSESSID_PREFIX$suffix", null)?.takeIf { it.isNotBlank() }
    }

    fun saveObsSessionCookie(username: String, cookie: String?) {
        val suffix = normalizeSessionUserKey(username)
        if (suffix.isBlank()) return
        val editor = prefs.edit()
        if (!cookie.isNullOrBlank()) {
            editor.putString("$KEY_OBS_PHPSESSID_PREFIX$suffix", cookie)
        } else {
            editor.remove("$KEY_OBS_PHPSESSID_PREFIX$suffix")
        }
        editor.apply()
    }

    fun clearSessionCookies(username: String) {
        saveSakaiSession(username, null)
        saveObsSessionCookie(username, null)
    }

    fun shouldNotifyAuthFailure(username: String, service: String): Boolean {
        val suffix = "${normalizeSessionUserKey(username)}_${service.lowercase()}"
        val countKey = "$KEY_AUTH_FAIL_COUNT_PREFIX$suffix"
        val notifyKey = "$KEY_AUTH_FAIL_NOTIFY_PREFIX$suffix"
        val newCount = prefs.getInt(countKey, 0) + 1
        prefs.edit().putInt(countKey, newCount).apply()
        if (newCount < AUTH_FAIL_CONSECUTIVE_THRESHOLD) {
            return false
        }
        val lastNotified = prefs.getLong(notifyKey, 0L)
        val now = System.currentTimeMillis()
        if (now - lastNotified >= AUTH_FAIL_COOLDOWN_MS) {
            prefs.edit().putLong(notifyKey, now).apply()
            return true
        }
        return false
    }

    fun clearAuthFailureNotified(username: String, service: String) {
        val suffix = "${normalizeSessionUserKey(username)}_${service.lowercase()}"
        prefs.edit()
            .remove("$KEY_AUTH_FAIL_COUNT_PREFIX$suffix")
            .remove("$KEY_AUTH_FAIL_NOTIFY_PREFIX$suffix")
            .apply()
    }

    private fun saveAccounts(accounts: List<SakaiAccount>) {
        val array = JSONArray()
        for (acc in accounts) {
            array.put(acc.toJson())
        }
        prefs.edit().putString(KEY_ACCOUNTS_JSON, array.toString()).apply()
    }

    fun hasCredentials(): Boolean {
        return getAccounts().isNotEmpty()
    }

    fun clearCredentials() {
        prefs.edit()
            .remove(KEY_USERNAME)
            .remove(KEY_PASSWORD)
            .remove(KEY_ACCOUNTS_JSON)
            .apply()
    }
}
