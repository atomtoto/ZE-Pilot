package com.atom.zepilot

import android.content.SharedPreferences
import com.atom.zepilot.core.AdapterCatalog
import com.atom.zepilot.core.VehicleDefinition
import java.io.File

/** The files both apps share. */
object Protocol {
    private val data = File(checkNotNull(System.getProperty("zepilot.protocol")) { "zepilot.protocol is not set" }, "data")
    val definition: VehicleDefinition = VehicleDefinition.decode(data.resolve("kangoo-ze.json").readText())
    val adapters: AdapterCatalog = AdapterCatalog.decode(data.resolve("adapters.json").readText())
    val ze33 = checkNotNull(definition.variant("ze33"))
    val ze22 = checkNotNull(definition.variant("ze22"))
}

/** Settings kept in memory. */
class MemoryPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): Map<String, *> = values
    override fun getString(key: String, default: String?): String? = values[key] as String? ?: default
    override fun getStringSet(key: String, default: Set<String>?): Set<String>? = throw UnsupportedOperationException()
    override fun getInt(key: String, default: Int): Int = values[key] as Int? ?: default
    override fun getLong(key: String, default: Long): Long = throw UnsupportedOperationException()
    override fun getFloat(key: String, default: Float): Float = throw UnsupportedOperationException()
    override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as Boolean? ?: default
    override fun contains(key: String): Boolean = key in values
    override fun edit(): SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val changes = mutableListOf<() -> Unit>()

        private fun change(action: () -> Unit) = apply { changes += action }

        override fun putString(key: String, value: String?) = change { if (value == null) values -= key else values[key] = value }
        override fun putStringSet(key: String, value: Set<String>?) = throw UnsupportedOperationException()
        override fun putInt(key: String, value: Int) = change { values[key] = value }
        override fun putLong(key: String, value: Long) = throw UnsupportedOperationException()
        override fun putFloat(key: String, value: Float) = throw UnsupportedOperationException()
        override fun putBoolean(key: String, value: Boolean) = change { values[key] = value }
        override fun remove(key: String) = change { values -= key }
        override fun clear() = change { values.clear() }
        override fun commit(): Boolean = true.also { changes.forEach { it() } }
        override fun apply() {
            commit()
        }
    }
}
