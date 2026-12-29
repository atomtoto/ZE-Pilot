package com.atom.zepilot.core

/** [done] computers out of [total] were read. [ecuId] is the one being read now. */
data class ScanProgress(val done: Int, val total: Int, val ecuId: String)

/** Reads the faults of the whole van. Use it inside [VehicleMonitor.exclusive]. */
class FaultScanner(
    private val session: ElmSession,
    private val definition: VehicleDefinition,
    private val clock: EngineClock = EngineClock.System,
) {
    /**
     * Asks every computer in turn. One that is silent or refuses does not stop the others: only a
     * lost connection does, with an [ElmError].
     */
    suspend fun scan(variant: VehicleVariant, isDemo: Boolean, onProgress: (ScanProgress) -> Unit = {}): FaultReport {
        val date = clock.now()
        val reader = FaultReader(session, definition)
        val ecus = definition.ecus.filter { ecu -> ecu.faults != null || ecu.layouts.any { it.faults != null } }
        val results = ecus.mapIndexed { index, ecu ->
            onProgress(ScanProgress(index, ecus.size, ecu.id))
            EcuReport(ecu, reader.read(ecu))
        }
        val odometer = SignalReader(session, definition).read(SignalIds.ODOMETER)
        return FaultReport(date, variant, isDemo, odometer, results)
    }
}
