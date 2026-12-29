package com.atom.zepilot.model

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.atom.zepilot.core.RefreshRate
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class DistanceUnit { KILOMETRES, MILES }

enum class TemperatureUnit { CELSIUS, FAHRENHEIT }

/** The color of the app, chosen with its icon: the blue of the first one, or the yellow of the postal vans. */
enum class Accent { BLUE, YELLOW }

/** The owner's choices, kept on the phone. Reading one in a composable follows its changes. */
class AppSettings(private val storage: SharedPreferences) {
    /** Id of a variant of the definition. */
    var variantId: String by stored("van", "ze33", SharedPreferences::getString, SharedPreferences.Editor::putString)
    var connectsAutomatically: Boolean by flag("connectsAutomatically", true)
    var refreshRate: RefreshRate by choice("refreshRate", RefreshRate.NORMAL)
    var distanceUnit: DistanceUnit by choice("distanceUnit", DistanceUnit.KILOMETRES)
    var temperatureUnit: TemperatureUnit by choice("temperatureUnit", TemperatureUnit.CELSIUS)
    var keepsScreenOn: Boolean by flag("keepsScreenOn", true)
    var accent: Accent by choice("accent", Accent.BLUE)
    var isWelcomeDone: Boolean by flag("isWelcomeDone", false)

    /** The system asks for Bluetooth twice at most: after that only its settings can allow it. */
    var hasAskedForBluetooth: Boolean by flag("hasAskedForBluetooth", false)

    /** Address typed by the owner for a Wi-Fi adapter. */
    var customHost: String by stored("customHost", "", SharedPreferences::getString, SharedPreferences.Editor::putString)
    var customPort: Int by stored("customPort", 35000, SharedPreferences::getInt, SharedPreferences.Editor::putInt)

    /** The last adapter that answered. The demo is never one. */
    var lastAdapter: AdapterChoice? by mutableStateOf(readLastAdapter())
        private set

    fun remember(adapter: AdapterChoice) {
        if (adapter == lastAdapter) return
        storage.edit {
            when (adapter) {
                is AdapterChoice.Bluetooth ->
                    putString(LAST_ADDRESS, adapter.address).putString(LAST_NAME, adapter.name).remove(LAST_HOST)
                is AdapterChoice.Wifi ->
                    putString(LAST_HOST, adapter.host).putInt(LAST_PORT, adapter.port)
                        .putString(LAST_NAME, adapter.name).remove(LAST_ADDRESS)
                is AdapterChoice.Demo -> return
            }
        }
        lastAdapter = adapter
    }

    private fun readLastAdapter(): AdapterChoice? {
        val name = storage.getString(LAST_NAME, null)
        storage.getString(LAST_ADDRESS, null)?.let { return AdapterChoice.Bluetooth(it, name) }
        return storage.getString(LAST_HOST, null)?.let { AdapterChoice.Wifi(it, storage.getInt(LAST_PORT, 0), name) }
    }

    private fun flag(key: String, default: Boolean) =
        stored(key, default, SharedPreferences::getBoolean, SharedPreferences.Editor::putBoolean)

    /** Kept by name. A name that no longer exists gives the default. */
    private inline fun <reified T : Enum<T>> choice(key: String, default: T) = stored(
        key, default,
        read = { name, _ -> getString(name, null)?.let { saved -> enumValues<T>().firstOrNull { it.name == saved } } },
        write = { name, value -> putString(name, value.name) },
    )

    private fun <T : Any> stored(
        key: String,
        default: T,
        read: SharedPreferences.(String, T) -> T?,
        write: SharedPreferences.Editor.(String, T) -> SharedPreferences.Editor,
    ) = object : ReadWriteProperty<AppSettings, T> {
        private var current by mutableStateOf(storage.read(key, default) ?: default)

        override fun getValue(thisRef: AppSettings, property: KProperty<*>): T = current

        override fun setValue(thisRef: AppSettings, property: KProperty<*>, value: T) {
            storage.edit { write(key, value) }
            current = value
        }
    }

    private companion object {
        const val LAST_ADDRESS = "lastAdapter.address"
        const val LAST_HOST = "lastAdapter.host"
        const val LAST_PORT = "lastAdapter.port"
        const val LAST_NAME = "lastAdapter.name"
    }
}
