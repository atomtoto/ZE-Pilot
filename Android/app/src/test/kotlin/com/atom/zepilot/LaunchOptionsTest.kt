package com.atom.zepilot

import com.atom.zepilot.core.SimulatedScenario
import com.atom.zepilot.model.Accent
import com.atom.zepilot.ui.Tab
import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchOptionsTest {
    @Test
    fun opensAGivenScreen() {
        val extras = mapOf("demo" to "charging", "tab" to "battery", "van" to "ze22", "accent" to "yellow")
        assertEquals(LaunchOptions(SimulatedScenario.CHARGING, Tab.BATTERY, "ze22", Accent.YELLOW), LaunchOptions.of(extras::get))
    }

    @Test
    fun opensNormallyWithoutThem() {
        assertEquals(LaunchOptions(null, Tab.OVERVIEW, null), LaunchOptions.of { null })
        assertEquals(LaunchOptions(), LaunchOptions.of(mapOf("demo" to "flying", "tab" to "nowhere")::get))
    }
}
