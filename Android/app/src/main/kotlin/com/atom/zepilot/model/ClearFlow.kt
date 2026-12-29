package com.atom.zepilot.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.atom.zepilot.core.ClearAuthorization
import com.atom.zepilot.core.ClearCheck
import com.atom.zepilot.core.ClearError
import com.atom.zepilot.core.ClearResult
import com.atom.zepilot.core.EcuDefinition
import com.atom.zepilot.core.EcuScanResult
import com.atom.zepilot.core.EngineClock
import com.atom.zepilot.core.FaultClearer
import com.atom.zepilot.core.VehicleDefinition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * Clearing the faults of one computer, step by step. The engine decides whether it may happen: this
 * class only shows its checks and passes the owner's decision on.
 */
class ClearFlow internal constructor(
    private val van: VanAccess,
    val ecu: EcuDefinition,
    private val definition: VehicleDefinition,
    private val scope: CoroutineScope,
    private val clock: EngineClock,
    private val onCleared: (EcuDefinition, EcuScanResult) -> Unit,
) {
    sealed interface Step {
        data object Introduction : Step
        data object Checking : Step

        /** [authorization] is there only if every check passed. */
        data class Checked(val checks: List<ClearCheck>, val authorization: ClearAuthorization?) : Step
        data object Clearing : Step
        data class Done(val result: ClearResult) : Step

        /** Nothing was sent. */
        data class Stopped(val reason: Reason) : Step
    }

    sealed interface Reason {
        data object NotOffered : Reason
        data object Expired : Reason
        data object Moving : Reason
        data class Van(val problem: VanProblem) : Reason
    }

    var step: Step by mutableStateOf(Step.Introduction)
        private set

    private var job: Job? = null

    fun check() {
        if (step == Step.Checking || step == Step.Clearing) return
        job?.cancel()
        step = Step.Checking
        job = scope.launch {
            val answer = van.ask { FaultClearer(it, definition, clock).prepare(ecu) }
            step = when (answer) {
                is VanAnswer.Failure -> Step.Stopped(Reason.Van(answer.problem))
                is VanAnswer.Success ->
                    answer.value?.let { Step.Checked(it.checks, it.authorization) } ?: Step.Stopped(Reason.NotOffered)
            }
            if ((step as? Step.Checked)?.authorization != null) {
                // The engine would refuse it from now on: the button must not stay.
                delay(VALIDITY)
                step = Step.Stopped(Reason.Expired)
            }
        }
    }

    /** Called once the owner confirmed. */
    fun clear(authorization: ClearAuthorization) {
        if ((step as? Step.Checked)?.authorization !== authorization) return
        job?.cancel()
        step = Step.Clearing
        job = scope.launch {
            step = try {
                when (val answer = van.ask { FaultClearer(it, definition, clock).clear(authorization) }) {
                    is VanAnswer.Success -> Step.Done(answer.value).also { onCleared(ecu, answer.value.remaining) }
                    is VanAnswer.Failure -> failure(answer.problem)
                }
            } catch (error: ClearError) {
                Step.Stopped(if (error is ClearError.VanMoving) Reason.Moving else Reason.Expired)
            }
        }
    }

    /** Cut short while clearing, nobody knows whether the request left: that is not "nothing was sent". */
    private fun failure(problem: VanProblem): Step = when (problem) {
        VanProblem.INTERRUPTED, VanProblem.LOST ->
            Step.Done(ClearResult(accepted = false, refusal = null, remaining = EcuScanResult.NoAnswer))
        VanProblem.ASLEEP, VanProblem.NO_ANSWER -> Step.Stopped(Reason.Van(problem))
    }

    /** The sheet is closed. A clearing under way still ends, since its outcome matters. */
    fun leave() {
        if (step != Step.Clearing) job?.cancel()
    }

    private companion object {
        /** A little less than the engine allows. */
        val VALIDITY = 28.seconds
    }
}
