package com.atom.zepilot.core

import java.time.Instant

/** What the van is doing, from fresh values only: [UNKNOWN] rather than an old guess. */
enum class VehicleActivity {
    CHARGING, DRIVING, READY, PARKED, UNKNOWN;

    companion object {
        // States of the definition: charge.mode 1 and 3 are the two ways of charging, charge.status
        // 3 is a charge in progress, vehicle.key 0 and 1 are off and on.
        private val CHARGING_MODES = setOf(1.0, 3.0)
        private const val CHARGE_IN_PROGRESS = 3.0
        private const val KEY_ON = 1.0
        private const val KEY_OFF = 0.0

        fun of(readings: Map<String, Reading>, now: Instant): VehicleActivity {
            val speed = readings.freshValue(SignalIds.SPEED, now)
            val key = readings.freshValue(SignalIds.KEY, now)
            return when {
                readings.freshValue(SignalIds.CHARGE_MODE, now) in CHARGING_MODES -> CHARGING
                readings.freshValue(SignalIds.CHARGE_STATUS, now) == CHARGE_IN_PROGRESS -> CHARGING
                speed != null && speed > 0 -> DRIVING
                key == KEY_ON && speed == 0.0 -> READY
                key == KEY_OFF -> PARKED
                else -> UNKNOWN
            }
        }
    }
}
