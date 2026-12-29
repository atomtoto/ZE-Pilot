package com.atom.zepilot

import com.atom.zepilot.core.SimulatedScenario
import com.atom.zepilot.model.Accent
import com.atom.zepilot.ui.Tab

/** Debug builds only: opens the app on a given screen, for tests and screenshots. */
data class LaunchOptions(
    val demo: SimulatedScenario? = null,
    val tab: Tab = Tab.OVERVIEW,
    val variantId: String? = null,
    val accent: Accent? = null,
) {
    companion object {
        /** `adb shell am start … --es demo driving --es tab battery --es van ze22 --es accent yellow`. */
        fun of(word: (String) -> String?): LaunchOptions {
            if (!BuildConfig.DEBUG) return LaunchOptions()
            return LaunchOptions(
                demo = SimulatedScenario.entries.firstOrNull { it.name.equals(word("demo"), ignoreCase = true) },
                tab = Tab.entries.firstOrNull { it.route == word("tab") } ?: Tab.OVERVIEW,
                variantId = word("van"),
                accent = Accent.entries.firstOrNull { it.name.equals(word("accent"), ignoreCase = true) },
            )
        }
    }
}
