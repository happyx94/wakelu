package com.lulabs.wakelu.test.v10mode

import android.content.Context
import android.content.SharedPreferences

/* Wakelu 1.1 lane M: in-memory stand-ins for the shimmed android.content.Context / SharedPreferences (the shape of
 * test/v10/shim, lane U). [Prefs.map] is the raw stored state, so a test can see whether a key EXISTS (not only what a
 * read returns). Fidelity gap (named): Android's SharedPreferencesImpl applies an editor asynchronously to disk but
 * in order in memory; here apply() is synchronous, which is the in-memory order the app relies on. */
class Prefs(initial: Map<String, Any> = emptyMap()) : SharedPreferences {
    val map = LinkedHashMap<String, Any>(initial)

    override fun getAll(): Map<String, *> = HashMap(map)
    override fun getString(key: String, defValue: String?): String? = map[key]?.let { it as String } ?: defValue
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = @Suppress("UNCHECKED_CAST") (map[key] as? Set<String>) ?: defValues
    override fun getInt(key: String, defValue: Int): Int = map[key]?.let { it as Int } ?: defValue
    override fun getLong(key: String, defValue: Long): Long = map[key]?.let { it as Long } ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = map[key]?.let { it as Float } ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key]?.let { it as Boolean } ?: defValue
    override fun contains(key: String): Boolean = map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private var clear = false
        override fun putString(key: String, value: String?): SharedPreferences.Editor = also { puts[key] = value }
        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor = also { puts[key] = values?.toSet() }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = also { puts[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = also { puts[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = also { puts[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = also { puts[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = also { puts[key] = null }
        override fun clear(): SharedPreferences.Editor = also { clear = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clear) map.clear()
            for ((k, v) in puts) if (v == null) map.remove(k) else map[k] = v
        }
    }
}

/** Device-protected storage only (WidgetPrefs / ClocksWidgetPrefs must never read credential-encrypted prefs). */
class Ctx(val files: MutableMap<String, Prefs> = LinkedHashMap(), private val deviceProtected: Boolean = false) : Context() {
    var ceReads = 0
    override fun createDeviceProtectedStorageContext(): Context = Ctx(files, deviceProtected = true)
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        if (!deviceProtected) { ceReads++; throw IllegalStateException("credential-encrypted prefs read: $name") }
        return files.getOrPut(name) { Prefs() }
    }
    fun base(): Prefs = files.getOrPut("widgets") { Prefs() }
    fun clocks(): Prefs = files.getOrPut("clocks_widgets") { Prefs() }
}
