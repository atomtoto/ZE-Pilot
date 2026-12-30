package com.atom.zepilot.model

import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.core.VehicleActivity

/** Values of the definition that a screen places itself. The engine has its own in [SignalIds]. */
object ValueIds {
    const val HEALTH = "battery.soh"
    const val ENERGY = "battery.energy"
    const val WARMEST = "battery.temperatureMax"
    const val INSULATION = "battery.insulation"
    const val INSULATION_RESISTANCE = "battery.insulationResistance"
    const val CONTACTORS = "battery.contactors"
    const val DISCHARGE_LIMIT = "battery.dischargeLimit"
    const val CHARGE_LIMIT = "battery.chargeLimit"
    const val CONSUMED_TOTAL = "battery.consumedTotal"
    const val LOW_VOLTAGE = "lowVoltage.battery"
    const val RANGE = "vehicle.range"
    const val MOTOR_ODOMETER = "evc.odometer"
    const val MOTOR_TEMPERATURE = "motor.statorTemperature"
    const val INVERTER_TEMPERATURE = "motor.inverterTemperature"
    const val OUTSIDE = "climate.outside"
    const val TRIP_CONSUMPTION = "trip.meanConsumption"
    const val PLUG = "charge.plug"
    const val MAINS_POWER = "charge.mainsPower"
    const val TIME_LEFT = "charge.timeLeft"
    const val PILOT_CURRENT = "charge.pilotCurrent"
    const val MODULE = "module"
    const val MODULE_MIN = "lbc.temperatureMin"
    const val MODULE_MEAN = "lbc.temperatureMean"
    const val MODULE_MAX = "lbc.temperatureMax"
    const val VIN = "vehicle.vin"

    /**
     * In pairs: the same limit as the motor controller, then the battery computer, report it.
     * A pair that agrees takes one line.
     */
    val BATTERY_LIMITS = listOf(DISCHARGE_LIMIT, "lbc.outputLimit", CHARGE_LIMIT, "lbc.inputLimit", "lbc.chargeLimit")
    val BATTERY_COUNTERS = listOf(
        "lbc.normalCharges", "lbc.quickCharges", "lbc.fullCharges", "lbc.partialCharges",
        "lbc.energyTotal", CONSUMED_TOTAL, "lbc.distance",
    )

    /** The computer that watches over the battery. Its version is the type of the battery. */
    const val BATTERY_ECU = "lbc"
}

/** The key values of the overview, in their order. */
object KeyValues {
    private const val MINIMUM = 4

    /**
     * What is worth a tile now. Once the van is known, a value it never gave leaves its place,
     * unless too few would remain.
     */
    fun choose(activity: VehicleActivity, isVanKnown: Boolean, hasAnswered: (String) -> Boolean): List<String> {
        val odometer = SignalIds.ODOMETER.takeIf { hasAnswered(it) || !hasAnswered(ValueIds.MOTOR_ODOMETER) }
        val all = listOfNotNull(
            SignalIds.SPEED.takeIf { activity == VehicleActivity.DRIVING },
            ValueIds.ENERGY,
            ValueIds.HEALTH,
            SignalIds.BATTERY_TEMPERATURE,
            ValueIds.LOW_VOLTAGE,
            odometer ?: ValueIds.MOTOR_ODOMETER,
            ValueIds.MOTOR_TEMPERATURE,
            ValueIds.INVERTER_TEMPERATURE,
            ValueIds.OUTSIDE,
            ValueIds.TRIP_CONSUMPTION,
        )
        if (!isVanKnown) return all
        val (known, unknown) = all.partition(hasAnswered)
        val kept = unknown.take((MINIMUM - known.size).coerceAtLeast(0))
        return all.filter { it in known || it in kept }
    }

    /** Asked for even while hidden: a value can come later. */
    val ALL: Set<String> = setOf(
        SignalIds.SPEED, ValueIds.ENERGY, ValueIds.HEALTH, SignalIds.BATTERY_TEMPERATURE, ValueIds.LOW_VOLTAGE,
        SignalIds.ODOMETER, ValueIds.MOTOR_ODOMETER, ValueIds.MOTOR_TEMPERATURE, ValueIds.INVERTER_TEMPERATURE,
        ValueIds.OUTSIDE, ValueIds.TRIP_CONSUMPTION,
    )
}
