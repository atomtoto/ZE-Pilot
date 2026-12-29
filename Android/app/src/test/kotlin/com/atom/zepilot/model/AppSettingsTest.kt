package com.atom.zepilot.model

import com.atom.zepilot.MemoryPreferences
import com.atom.zepilot.core.RefreshRate
import com.atom.zepilot.core.SimulatedScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    private val storage = MemoryPreferences()

    @Test
    fun startsWithTheDefaults() {
        val settings = AppSettings(storage)
        assertEquals("ze33", settings.variantId)
        assertTrue(settings.connectsAutomatically)
        assertTrue(settings.keepsScreenOn)
        assertFalse(settings.isWelcomeDone)
        assertEquals(RefreshRate.NORMAL, settings.refreshRate)
        assertEquals(DistanceUnit.KILOMETRES, settings.distanceUnit)
        assertEquals(TemperatureUnit.CELSIUS, settings.temperatureUnit)
        assertEquals(35000, settings.customPort)
        assertEquals(Accent.BLUE, settings.accent)
        assertNull(settings.lastAdapter)
    }

    @Test
    fun keepsTheChoices() {
        AppSettings(storage).apply {
            variantId = "ze22"
            connectsAutomatically = false
            refreshRate = RefreshRate.SLOW
            distanceUnit = DistanceUnit.MILES
            temperatureUnit = TemperatureUnit.FAHRENHEIT
            customHost = "10.0.0.1"
            customPort = 23
            accent = Accent.YELLOW
        }
        val settings = AppSettings(storage)
        assertEquals("ze22", settings.variantId)
        assertFalse(settings.connectsAutomatically)
        assertEquals(RefreshRate.SLOW, settings.refreshRate)
        assertEquals(DistanceUnit.MILES, settings.distanceUnit)
        assertEquals(TemperatureUnit.FAHRENHEIT, settings.temperatureUnit)
        assertEquals("10.0.0.1", settings.customHost)
        assertEquals(23, settings.customPort)
        assertEquals(Accent.YELLOW, settings.accent)
    }

    @Test
    fun remembersTheLastRealAdapter() {
        val bluetooth = AdapterChoice.Bluetooth("AA:BB:CC:DD:EE:FF", "IOS-Vlink")
        val wifi = AdapterChoice.Wifi("192.168.0.10", 35000, null)
        AppSettings(storage).remember(bluetooth)
        assertEquals(bluetooth, AppSettings(storage).lastAdapter)
        AppSettings(storage).remember(wifi)
        assertEquals(wifi, AppSettings(storage).lastAdapter)
        AppSettings(storage).remember(AdapterChoice.Demo(SimulatedScenario.DRIVING))
        assertEquals("the demo is not an adapter", wifi, AppSettings(storage).lastAdapter)
    }

    @Test
    fun aChoiceThatNoLongerExistsGivesTheDefault() {
        storage.edit().putString("refreshRate", "FASTEST").apply()
        assertEquals(RefreshRate.NORMAL, AppSettings(storage).refreshRate)
    }
}
