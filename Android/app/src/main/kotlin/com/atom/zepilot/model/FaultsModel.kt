package com.atom.zepilot.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.atom.zepilot.core.EcuDefinition
import com.atom.zepilot.core.EcuReport
import com.atom.zepilot.core.EcuScanResult
import com.atom.zepilot.core.EngineClock
import com.atom.zepilot.core.Fault
import com.atom.zepilot.core.FaultDetail
import com.atom.zepilot.core.FaultReader
import com.atom.zepilot.core.FaultReport
import com.atom.zepilot.core.FaultScanner
import com.atom.zepilot.core.ScanProgress
import com.atom.zepilot.core.VehicleDefinition
import com.atom.zepilot.core.VehicleVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** The faults of the van: the scan, its report, and what the computers keep with each fault. */
class FaultsModel(
    private val van: VanAccess,
    private val definition: VehicleDefinition,
    private val scope: CoroutineScope,
    private val clock: EngineClock,
    private val variant: () -> VehicleVariant,
    private val isDemo: () -> Boolean,
) {
    /** The computer being read, null when no scan is running. */
    var progress: ScanProgress? by mutableStateOf(null)
        private set

    /** The last scan of this connection. */
    var report: FaultReport? by mutableStateOf(null)
        private set

    /** Why the last scan stopped before its end. */
    var problem: VanProblem? by mutableStateOf(null)
        private set

    /** The clearing on screen. Kept here, turning the phone does not lose its outcome. */
    var clearing: ClearFlow? by mutableStateOf(null)
        private set

    private var job: Job? = null

    fun scan() {
        if (job?.isActive == true) return
        problem = null
        job = scope.launch {
            try {
                val answer = van.ask { session ->
                    FaultScanner(session, definition, clock).scan(variant(), isDemo()) { progress = it }
                }
                when (answer) {
                    is VanAnswer.Success -> report = answer.value
                    is VanAnswer.Failure -> problem = answer.problem
                }
            } finally {
                // Another scan may be waiting for this one to end.
                if (job === coroutineContext.job) progress = null
            }
        }
    }

    /** Keeps the report of the scan before. */
    fun cancel() {
        job?.cancel()
        progress = null
    }

    internal fun forget() {
        cancel()
        closeClearing()
        report = null
        problem = null
    }

    fun fault(ecuId: String, code: String): Fault? =
        report?.faults?.firstOrNull { it.ecuId == ecuId && it.codeText == code }

    suspend fun details(fault: Fault): VanAnswer<List<FaultDetail>> =
        van.ask { FaultReader(it, definition).details(fault) }

    /** Does nothing for a computer that offers no clearing. The checks tell later which version it really is. */
    fun openClearing(ecu: EcuDefinition, layoutId: String?) {
        if (ecu.faults(layoutId)?.clear != null) clearing = ClearFlow(van, ecu, definition, scope, clock, ::replace)
    }

    fun closeClearing() {
        clearing?.leave()
        clearing = null
    }

    /** After a clearing, the report shows what the computer still has. */
    private fun replace(ecu: EcuDefinition, result: EcuScanResult) {
        val old = report ?: return
        report = old.copy(results = old.results.map { if (it.ecu.id == ecu.id) EcuReport(it.ecu, result) else it })
    }
}
