package com.atom.zepilot.core

import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A safety condition and what the van answered about it just now. */
data class ClearCheck(val signalId: String, val outcome: Outcome) {
    sealed interface Outcome {
        data object Passed : Outcome
        data class Failed(val value: Double) : Outcome

        /** The van gave no value: not knowing is not a permission. */
        data object Unknown : Outcome
    }
}

/**
 * The right to clear the faults of one computer, once, for a short time. Only [FaultClearer] makes
 * one, after every check has passed.
 */
sealed interface ClearAuthorization {
    val ecuId: String
    val date: Instant
}

/** [authorization] exists only when every check passed. */
data class ClearPreparation(
    val ecuId: String,
    val checks: List<ClearCheck>,
    val authorization: ClearAuthorization?,
)

data class ClearResult(
    /** The computer confirmed the clearing. */
    val accepted: Boolean,
    /** Its reason for refusing, null when it gave none. */
    val refusal: NegativeCode?,
    /** Faults read again afterwards: those still present come back at once. */
    val remaining: EcuScanResult,
)

/** Nothing was sent to the van, for the reason given. */
sealed class ClearError(message: String) : Exception(message) {
    class NotAuthorized : ClearError("The authorization was already used or belongs to another connection")
    class Expired : ClearError("The checks are too old and must be made again")
    class VanMoving : ClearError("The van is moving, or its speed is unknown")
}

/**
 * Clears stored faults: the only thing the engine ever changes in the van.
 *
 * It takes two steps so that the owner decides with the checks in view: [prepare] reads the safety
 * conditions, [clear] acts. Use both inside [VehicleMonitor.exclusive].
 */
class FaultClearer(
    private val session: ElmSession,
    private val definition: VehicleDefinition,
    private val clock: EngineClock = EngineClock.System,
) {
    private val signals = SignalReader(session, definition)

    private class Granted(
        val session: ElmSession,
        override val ecuId: String,
        val layoutId: String?,
        val request: Bytes,
        override val date: Instant,
    ) : ClearAuthorization {
        private val isUsed = AtomicBoolean(false)

        fun use(): Boolean = isUsed.compareAndSet(false, true)
    }

    /**
     * Null when clearing is not published for this computer, which must then not offer it. Throws
     * [ElmError] when the computer does not tell clearly which version it is: how to clear it is
     * then not known either.
     */
    suspend fun prepare(ecu: EcuDefinition): ClearPreparation? {
        val layoutId = if (ecu.layouts.isEmpty()) null else layoutId(session.layout(ecu))
        val request = ecu.faults(layoutId)?.clear ?: return null
        val checks = definition.clearChecks.map { ClearCheck(it.signal, outcome(it)) }
        val isSafe = checks.isNotEmpty() && checks.all { it.outcome == ClearCheck.Outcome.Passed }
        val authorization = if (isSafe) Granted(session, ecu.id, layoutId, request, clock.now()) else null
        return ClearPreparation(ecu.id, checks, authorization)
    }

    private fun layoutId(detection: LayoutDetection): String? = when (detection) {
        is LayoutDetection.Detected -> detection.layout.id
        LayoutDetection.Unknown -> null
        LayoutDetection.NoAnswer, LayoutDetection.Inconclusive -> throw ElmError.Failed(ElmFailure.NO_DATA)
    }

    /**
     * Checks the speed once more, sends the request once, and reads the faults again. Throws
     * [ClearError] when nothing was sent.
     *
     * Once the request may have left there is always a result, even if the connection broke: the
     * faults may be gone, and failing to read them again is part of the result.
     */
    suspend fun clear(authorization: ClearAuthorization): ClearResult {
        val granted = authorization as Granted
        if (granted.session !== session || !granted.use()) throw ClearError.NotAuthorized()
        if (granted.date.durationUntil(clock.now()) !in Duration.ZERO..VALIDITY) throw ClearError.Expired()
        val ecu = definition.ecu(granted.ecuId) ?: throw ClearError.NotAuthorized()
        val speedCheck = definition.clearChecks.firstOrNull { it.signal == SignalIds.SPEED }
        if (speedCheck == null || outcome(speedCheck) != ClearCheck.Outcome.Passed) throw ClearError.VanMoving()

        val reply = nullIfFailed { session.clearFaults(ecu, granted.layoutId, granted.request) }
        return ClearResult(
            accepted = reply is DiagnosticReply.Positive,
            refusal = (reply as? DiagnosticReply.Negative)?.code,
            remaining = nullIfFailed { FaultReader(session, definition).read(ecu) } ?: EcuScanResult.NoAnswer,
        )
    }

    private suspend fun <T> nullIfFailed(action: suspend () -> T): T? = try {
        action()
    } catch (_: ElmError) {
        null
    }

    private suspend fun outcome(check: ClearCheckDefinition): ClearCheck.Outcome {
        val value = signals.read(check.signal) ?: return ClearCheck.Outcome.Unknown
        return if (check.accepts(value)) ClearCheck.Outcome.Passed else ClearCheck.Outcome.Failed(value)
    }

    private companion object {
        /** Time to read the confirmation, not to drive off. */
        val VALIDITY = 30.seconds
    }
}
