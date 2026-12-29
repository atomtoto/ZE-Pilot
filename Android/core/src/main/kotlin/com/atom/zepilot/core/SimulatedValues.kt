package com.atom.zepilot.core

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What the simulated van is doing. */
enum class SimulatedScenario { PARKED, DRIVING, CHARGING, ASLEEP }

/** Values of the demo at one moment, by signal id. A signal that is absent is answered as not available. */
internal class SimulatedValues(val numbers: Map<String, Double>, val texts: Map<String, String>) {
    companion object {
        const val DEMO_VIN = "VF1DEMO0000000000"

        /** Depends only on its parameters, so that a test and a screenshot can be repeated. */
        fun at(seconds: Double, scenario: SimulatedScenario, variant: VehicleVariant): SimulatedValues {
            val state = SimulatedState(seconds, scenario, variant)
            val numbers = buildMap {
                putBattery(state)
                putDriving(state)
                putMotor(state)
                putCharging(state)
                putCharger(state)
                putComfort(state)
                putChargeLog()
            }
            return SimulatedValues(numbers, mapOf("vehicle.vin" to DEMO_VIN))
        }
    }
}

/** The few quantities everything else follows from. */
private class SimulatedState(val seconds: Double, scenario: SimulatedScenario, val variant: VehicleVariant) {
    /** The two vans of the demo differ by their battery, charger and inverter. */
    val isLarge = variant.id == "ze33"
    val isDriving = scenario == SimulatedScenario.DRIVING
    val isPlugged = scenario == SimulatedScenario.CHARGING

    val soc = when (scenario) {
        SimulatedScenario.DRIVING -> max(0.0, 72 - seconds / 75)
        // Faster than a real charge, so that the demo moves.
        SimulatedScenario.CHARGING -> min(100.0, 46 + seconds / 18)
        SimulatedScenario.PARKED, SimulatedScenario.ASLEEP -> 72.0
    }
    val isCharging = isPlugged && soc < 100
    val isKeyOn = isDriving || scenario == SimulatedScenario.PARKED

    val speed = if (isDriving) max(0.0, 48 + 26 * sin(LONG_WAVE * seconds) + 7 * sin(SHORT_WAVE * seconds)) else 0.0

    /** km/h per second. */
    private val acceleration = if (speed > 0) {
        26 * LONG_WAVE * cos(LONG_WAVE * seconds) + 7 * SHORT_WAVE * cos(SHORT_WAVE * seconds)
    } else {
        0.0
    }

    /** Integral of the speed, in km. */
    val distance = if (isDriving) {
        val waves = 26 / LONG_WAVE * (1 - cos(LONG_WAVE * seconds)) + 7 / SHORT_WAVE * (1 - cos(SHORT_WAVE * seconds))
        (48 * seconds + waves) / 3600
    } else {
        0.0
    }

    /** kW taken from the grid. A full battery takes nothing more, even with the cable still in. */
    val mainsPower = if (!isCharging) 0.0 else if (isLarge) 7.2 else 3.5

    /** kW taken from the battery, negative when it fills. */
    val power = when {
        isDriving ->
            (0.9 + 0.09 * speed + 0.0006 * speed * speed + 0.55 * acceleration * speed / 10).coerceIn(-25.0, 44.0)
        isPlugged -> -CHARGER_EFFICIENCY * mainsPower
        else -> 0.35
    }

    /** kWh taken from the battery since the start of the drive. */
    val energyUsed = if (isDriving) variant.usableEnergy * (72 - soc) / 100 else 0.0
    val voltage = 346 + 0.5 * soc - 0.12 * power
    val current = -power * 1000 / voltage
    val cells = List(CELLS) { index ->
        val number = index + 1
        voltage / CELLS + 0.004 * sin(number * 1.7) - if (number == WEAK_CELL) 0.012 else 0.0
    }
    val packTemperature = 19 + if (isDriving || isPlugged) min(8.0, seconds / 300) else 0.0

    /** The large battery leaves every third place empty. */
    val modules = (1..24).filter { !isLarge || (it <= 17 && it % 3 != 0) }.associateWith { packTemperature + it % 3 - 1 }
    val odometer = 48213 + distance
    val isAwake = scenario != SimulatedScenario.ASLEEP
    val lowVoltage = if (isAwake) 14.2 else 12.6

    /** Minutes to a full charge, null when not charging. */
    val timeLeft =
        if (isCharging) ceil((100 - soc) / 100 * variant.usableEnergy / (CHARGER_EFFICIENCY * mainsPower) * 60) else null

    /** °C. The motor and its electronics are warm after a drive only. */
    fun motorTemperature(whileDriving: Double): Double = if (isDriving) whileDriving else whileDriving - 15

    private companion object {
        const val LONG_WAVE = 2 * PI / 67
        const val SHORT_WAVE = 2 * PI / 19
        const val CELLS = 96
        const val WEAK_CELL = 37
    }
}

private const val CHARGER_EFFICIENCY = 0.92
private const val MAINS_VOLTAGE = 230.0

private fun flag(value: Boolean): Double = if (value) 1.0 else 0.0

private fun MutableMap<String, Double>.putAll(value: Double, vararg ids: String) = ids.forEach { put(it, value) }

private fun MutableMap<String, Double>.putBattery(state: SimulatedState) {
    putAll(state.soc, "battery.soc", "lbc.soc", "lbc.rawSoc", "vehicle.dashboardSoc")
    putAll(91.0, "battery.soh", "lbc.soh")
    put("lbc.sohMin", 90.0)
    putAll(state.voltage, "battery.voltage", "lbc.packVoltage", "lbc.cellSum")
    putAll(state.current, "battery.current", "lbc.current")
    put("battery.energy", state.variant.usableEnergy * state.soc / 100)
    put("battery.temperature", state.packTemperature)
    putAll(state.packTemperature + 1, "battery.temperatureMax", "lbc.temperatureMax")
    put("lbc.temperatureMin", state.modules.values.min())
    put("lbc.temperatureMean", state.modules.values.average())
    state.modules.forEach { (number, temperature) -> put("module.$number", temperature) }
    put("lbc.cellMin", state.cells.min())
    put("lbc.cellMax", state.cells.max())
    state.cells.forEachIndexed { index, volts -> put("cell.${index + 1}", volts) }
    putAll(44.0, "battery.dischargeLimit", "lbc.outputLimit")
    putAll(38.0, "battery.chargeLimit", "lbc.inputLimit")
    putAll(1200.0, "battery.insulationResistance", "lbc.isolation")
    put("battery.insulation", 0.0)
    putAll(2.0, "battery.contactors", "lbc.interlock")
    put("lbc.relays", 1.0)
    put("lbc.resistance", 95.0)
    put("lbc.capacity", 0.91 * if (state.isLarge) 118 else 65)
    for (group in 1..24) put("balancing.$group", 0.0)
    put("battery.consumedTotal", 8450.0)
    put("lbc.energyTotal", 9120.0)
    put("lbc.distance", state.odometer - 5)
    put("lbc.quickCharges", 0.0)
    put("lbc.normalCharges", 640.0)
    put("lbc.fullCharges", 210.0)
    put("lbc.partialCharges", 430.0)
}

private fun MutableMap<String, Double>.putDriving(state: SimulatedState) {
    val range = state.soc * if (state.isLarge) 2.1 else 1.2
    put("vehicle.speed", state.speed)
    put("vehicle.key", flag(state.isKeyOn))
    put("vehicle.gear", if (state.isDriving) 4.0 else 1.0)
    put("vehicle.accelerator", if (state.isDriving) max(0.0, state.power) / 44 * 100 else 0.0)
    put("vehicle.brake", 1.0)
    put("vehicle.parkingBrake", flag(!state.isDriving))
    // No speed is set, so "vehicle.cruiseSpeed" is not available.
    putAll(0.0, "vehicle.ecoMode", "vehicle.cruise")
    put("vehicle.startRefusal", flag(state.isPlugged))
    put("vehicle.range", range)
    put("vehicle.rangeEco", range * 1.15)
    put("vehicle.rangeMin", range * 0.8)
    put("vehicle.meanConsumption", 17.8)
    putAll(state.odometer, "vehicle.odometer", "evc.odometer")
    put("trip.distance", 36 + state.distance)
    put("trip.energy", 6.4 + state.energyUsed)
    put("trip.meanConsumption", 17.4)
    put("trip.recovered", 1.3)
    put("trip.accessories", 0.9)
}

private fun MutableMap<String, Double>.putMotor(state: SimulatedState) {
    put("motor.speed", state.speed * 72)
    put("motor.torque", if (state.isDriving) state.power * (if (state.power > 0) 4.2 else 4.5) else 0.0)
    put("motor.converterCoolant", state.motorTemperature(31.0))
    put("motor.inverterTemperature", state.motorTemperature(34.0))
    put("motor.powerStageTemperature", state.motorTemperature(38.0))
    put("motor.statorTemperature", state.motorTemperature(47.0))
    putAll(state.motorTemperature(52.0), "motor.excitationTemperature", "motor.rotorTemperature")
}

private fun MutableMap<String, Double>.putCharging(state: SimulatedState) {
    put("charge.mode", flag(state.isCharging))
    put("charge.plug", if (state.isPlugged) 2.0 else 0.0)
    put("charge.supply", flag(state.isPlugged))
    put("charge.finished", flag(state.isPlugged && !state.isCharging))
    put("charge.status", if (state.isCharging) 3.0 else if (state.isPlugged) 2.0 else 0.0)
    putAll(state.mainsPower, "charge.mainsPower", "chargeControl.mainsPower")
    putAll(if (state.isLarge) 7.4 else 3.7, "charge.batteryLimit", "lbc.chargeLimit")
    put("charge.pilotCurrent", if (!state.isPlugged) 0.0 else if (state.isLarge) 32.0 else 16.0)
    state.timeLeft?.let { put("charge.timeLeft", it) }
}

private fun MutableMap<String, Double>.putCharger(state: SimulatedState) {
    val outputPower = CHARGER_EFFICIENCY * state.mainsPower
    put("charger.mainsVoltage", if (state.isPlugged) MAINS_VOLTAGE else 0.0)
    put("charger.mainsCurrent", state.mainsPower * 1000 / MAINS_VOLTAGE)
    put("charger.frequency", if (state.isPlugged) 50.0 else 0.0)
    put("charger.earth", 60.0)
    put("charger.outputPower", outputPower)
    put("charger.outputVoltage", if (state.isCharging) state.voltage else 0.0)
    put("charger.outputCurrent", outputPower * 1000 / state.voltage)
    put("charger.coolantIn", 28.0)
    put("charger.coolantOut", 31.0)
    put("charger.state", if (state.isCharging) 85.0 else 1.0)
    put("chargeControl.availableCurrent", if (state.isPlugged) 32.0 else 0.0)
    put("chargeControl.lock", flag(state.isPlugged))
}

/** Climate, 12 V network, doors and service. */
private fun MutableMap<String, Double>.putComfort(state: SimulatedState) {
    put("climate.outside", 14.0)
    put("climate.heaterWater", 24.0)
    putAll(0.0, "climate.heaterPower", "climate.compressorPower", "climate.compressorSpeed", "climate.preheating")
    put("climate.refrigerantPressure", 6.5)
    put("climate.blower", 20.0)
    putAll(state.lowVoltage, "lowVoltage.battery", "lbc.lowVoltage")
    put("lowVoltage.batteryCurrent", 3.0)
    put("lowVoltage.converterState", if (state.isAwake) 2.0 else 0.0)
    put("lowVoltage.converterVoltage", 14.2)
    put("lowVoltage.converterCurrent", 22.0)
    put("lowVoltage.converterLoad", 14.0)
    put("service.distance", 11800.0)
    put("service.months", 7.0)
    putAll(0.0, "door.frontLeft", "door.frontRight", "door.rearLeft", "door.rearRight", "door.back")
}

private class SimulatedCharge(
    val odometer: Int,
    val end: Int,
    val type: Int,
    val soc: Double,
    val temperature: Int,
    val minutes: Int,
)

/** The last ten charges, the newest last, as in the van. */
private val CHARGES = listOf(
    SimulatedCharge(46817, 0, 0, 100.0, 14, 214),
    SimulatedCharge(46962, 0, 0, 100.0, 13, 187),
    SimulatedCharge(47098, 1, 0, 84.0, 15, 96),
    SimulatedCharge(47241, 0, 4, 100.0, 12, 243),
    SimulatedCharge(47389, 0, 0, 100.0, 12, 205),
    SimulatedCharge(47530, 1, 0, 91.4, 16, 128),
    SimulatedCharge(47684, 0, 0, 100.0, 17, 226),
    SimulatedCharge(47839, 0, 4, 100.0, 15, 231),
    SimulatedCharge(47991, 0, 0, 100.0, 18, 209),
    SimulatedCharge(48127, 0, 0, 100.0, 19, 178),
)

private fun MutableMap<String, Double>.putChargeLog() = CHARGES.forEachIndexed { index, charge ->
    val number = index + 1
    put("chargeLog.odometer.$number", charge.odometer.toDouble())
    put("chargeLog.end.$number", charge.end.toDouble())
    put("chargeLog.type.$number", charge.type.toDouble())
    put("chargeLog.soc.$number", charge.soc)
    put("chargeLog.temperature.$number", charge.temperature.toDouble())
    put("chargeLog.duration.$number", charge.minutes.toDouble())
}
