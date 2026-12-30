package dev.readonmob.reader

import android.content.SharedPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryViewPreferenceJvmTest {

    @Test
    fun defaultsToGridViewAndPersistsListChoiceWithoutPrivatePreviewState() {
        val backing = LinkedHashMap<String, Any?>()
        val prefs = InMemorySharedPreferences(backing)

        assertTrue(LibraryViewPreference.isGridView(prefs))

        LibraryViewPreference.setGridView(prefs, gridView = false)
        assertFalse(LibraryViewPreference.isGridView(prefs))

        // Reading through a new preferences handle simulates cold start restoration.
        val freshPrefs = InMemorySharedPreferences(backing)
        assertFalse(LibraryViewPreference.isGridView(freshPrefs))
        assertEqualsOnlyGridPreference(backing)

        LibraryViewPreference.setGridView(freshPrefs, gridView = true)
        assertTrue(LibraryViewPreference.isGridView(freshPrefs))
    }

    private fun assertEqualsOnlyGridPreference(backing: Map<String, Any?>) {
        assertTrue(LibraryViewPreference.KEY_LIBRARY_GRID_VIEW in backing)
        assertFalse(backing.keys.any { it.contains("expand", ignoreCase = true) || it.contains("preview", ignoreCase = true) })
    }

    private class InMemorySharedPreferences(
        private val values: MutableMap<String, Any?>,
    ) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = HashMap(values)
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) values.clear()
                pending.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
            }
        }
    }
}
