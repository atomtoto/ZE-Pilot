package com.atom.zepilot.model

/** The last charges, which the van keeps as six lists of ten: one for each figure. */
object ChargeLog {
    const val ODOMETER = "chargeLog.odometer"
    const val END = "chargeLog.end"
    const val TYPE = "chargeLog.type"
    const val SOC = "chargeLog.soc"
    const val TEMPERATURE = "chargeLog.temperature"
    const val DURATION = "chargeLog.duration"
    val IDS = setOf(ODOMETER, END, TYPE, SOC, TEMPERATURE, DURATION)

    private const val COUNT = 10

    /** A figure the van did not give is null. [distance] is in km since the charge before. */
    data class Charge(
        val soc: Double?,
        val type: Double?,
        val end: Double?,
        val duration: Double?,
        val temperature: Double?,
        val distance: Double?,
    )

    /**
     * The charges found with [value], the newest first: the van gives the newest last. A place
     * without a distance counter was never used.
     */
    fun read(value: (String) -> Double?): List<Charge> = (COUNT downTo 1).mapNotNull { number ->
        val odometer = value("$ODOMETER.$number") ?: return@mapNotNull null
        Charge(
            soc = value("$SOC.$number"),
            type = value("$TYPE.$number"),
            end = value("$END.$number"),
            duration = value("$DURATION.$number"),
            temperature = value("$TEMPERATURE.$number"),
            // A counter that went back was replaced: the difference means nothing.
            distance = value("$ODOMETER.${number - 1}")?.let { odometer - it }?.takeIf { it >= 0 },
        )
    }
}
