package tr.edu.deu.sakainotifier

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tr.edu.deu.sakainotifier.data.model.SakaiNotification
import tr.edu.deu.sakainotifier.data.storage.NotificationStateManager

class NotificationStateManagerTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals.add(key)
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private fun sampleNotification(id: String, title: String = "Duyuru $id"): SakaiNotification {
        return SakaiNotification(
            sakaiId = id,
            contentHash = "hash_$id",
            title = title,
            body = "İçerik $id",
            siteTitle = "BLM 301",
            url = "https://online.deu.edu.tr/portal",
            publishedAt = "01.12.2026 10:00",
            rawJson = "{}",
            accountUsername = "20240001@ogr.deu.edu.tr",
            isEmail = false
        )
    }

    @Test
    fun filterNewNotifications_silentBootstrapReturnsEmptyListOnFirstRun() {
        val manager = NotificationStateManager(InMemorySharedPreferences())
        manager.checkAccountSwitch("20240001@ogr.deu.edu.tr")
        assertTrue(manager.isFirstBoot)

        val initialBatch = (1..8).map { sampleNotification("id_$it") }
        val firstRunAlerts = manager.filterNewNotifications(initialBatch)

        assertTrue("First run must be silent (0 alerts)", firstRunAlerts.isEmpty())
        assertFalse(manager.isFirstBoot)

        // Subsequent poll with the same items must still return empty
        val secondRunAlerts = manager.filterNewNotifications(initialBatch)
        assertTrue(secondRunAlerts.isEmpty())

        // A genuinely new item after bootstrap must be returned
        val withNewItem = initialBatch + sampleNotification("id_9", "Yeni Sınav Duyurusu")
        val thirdRunAlerts = manager.filterNewNotifications(withNewItem)
        assertEquals(1, thirdRunAlerts.size)
        assertEquals("id_9", thirdRunAlerts.first().sakaiId)
    }

    @Test
    fun filterNewNotifications_isolatesAccountsIndependently() {
        val manager = NotificationStateManager(InMemorySharedPreferences())

        manager.checkAccountSwitch("student1@ogr.deu.edu.tr")
        val batch1 = listOf(sampleNotification("s1"))
        assertTrue(manager.filterNewNotifications(batch1).isEmpty())

        // Switching to student2 must trigger independent silent bootstrap
        manager.checkAccountSwitch("student2@ogr.deu.edu.tr")
        assertTrue(manager.isFirstBoot)
        assertTrue(manager.filterNewNotifications(batch1).isEmpty())
        assertFalse(manager.isFirstBoot)
    }
}
