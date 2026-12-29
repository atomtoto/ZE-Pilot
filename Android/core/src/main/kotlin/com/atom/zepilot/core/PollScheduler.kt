package com.atom.zepilot.core

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The entries that one request serves: the same bytes to the same computer are sent once. */
internal class Poll(val ecu: EcuDefinition, val send: Bytes, val entries: List<RequestDefinition>)

/** What to do next on the bus. */
internal sealed interface PollStep {
    data class Ask(val poll: Poll) : PollStep
    data class DetectLayout(val ecu: EcuDefinition) : PollStep
    data class Listen(val broadcast: BroadcastDefinition) : PollStep
}

/**
 * Decides what to ask and when, for one connection. It holds no coroutine and no clock: the caller
 * gives the time, which makes every rule testable.
 */
internal class PollScheduler(definition: VehicleDefinition) {
    /** Signals on screen. */
    var demand: Set<String> = emptySet()
        set(value) {
            if (value != field) candidates = null
            field = value
        }

    var rate: RefreshRate = RefreshRate.NORMAL
        set(value) {
            if (value != field) candidates = null
            field = value
        }

    /** Something that can be scheduled. [ecu] is null for what is only listened to. */
    private class Task(val step: PollStep, val ecu: EcuDefinition?, val entries: List<SignalSource>) {
        var lastStart: Instant? = null

        /** Asked without an answer: worth another try before a long period is over. */
        var isUnanswered = false
        var isUnsupported = false
    }

    /** A task that is wanted now, at the period of its most demanding entry. */
    private class Candidate(val task: Task, val period: Duration)

    private class EcuHealth {
        var misses = 0
        var lastMiss: Instant = Instant.EPOCH
        var backOff: Duration = Duration.ZERO
    }

    private val tasks: List<Task> = definition.requests
        .groupBy { it.ecu to it.send }
        .map { (key, entries) ->
            val ecu = checkNotNull(definition.ecu(key.first))
            Task(PollStep.Ask(Poll(ecu, key.second, entries)), ecu, entries)
        } + definition.broadcasts.map { Task(PollStep.Listen(it), null, listOf(it)) }

    /** Kept between two changes of what is wanted: it is read for every step. */
    private var candidates: List<Candidate>? = null

    private val layouts = mutableMapOf<String, LayoutDetection>()
    private val health = mutableMapOf<String, EcuHealth>()
    private var lastListening: Instant? = null

    /** Computers asked in vain in the present round, and complete rounds since the last answer. */
    private val silentEcus = mutableSetOf<String>()
    private var silentRounds = 0

    /** Three rounds without any answer: the van may have fallen asleep. */
    val isVanSilent: Boolean get() = silentRounds >= SILENT_ROUNDS

    /** The most overdue step that is due, null when there is nothing to do yet. */
    fun next(now: Instant, selectedEcu: String?, canListen: Boolean): PollStep? {
        val due = due(now, canListen)
        val top = due.maxOfOrNull { score(it, now) } ?: return null
        // Changing computer costs several commands: a poll nearly as urgent for the same one goes first.
        val sameEcu = due.filter { it.task.ecu?.id == selectedEcu && it.task.ecu != null }
            .filter { score(it, now) >= top * NEARLY_AS_URGENT }
        val task = sameEcu.ifEmpty { due }.maxBy { score(it, now) }.task
        val ecu = task.ecu
        return if (ecu != null && ecu.layouts.isNotEmpty() && ecu.id !in layouts) PollStep.DetectLayout(ecu) else task.step
    }

    /** How long there is nothing to do, null when nothing is wanted at all. */
    fun waitingTime(now: Instant, canListen: Boolean): Duration? =
        candidates(canListen).minOfOrNull { remainingTime(it, now) }

    fun started(step: PollStep, now: Instant) {
        if (step is PollStep.DetectLayout) return
        tasks.first { it.step == step }.apply {
            lastStart = now
            isUnanswered = false
        }
        if (step is PollStep.Listen) lastListening = now
    }

    fun answered(ecu: EcuDefinition) {
        health.remove(ecu.id)
        restartRounds()
    }

    /** The answer to [poll] did not come, or not whole. */
    fun unanswered(poll: Poll) {
        task(poll).isUnanswered = true
    }

    /** The van is awake, but [ecu] must be asked the same thing again, less and less often. */
    fun answeredUnclearly(ecu: EcuDefinition, now: Instant) {
        spare(ecu, now)
        restartRounds()
    }

    /** A round without an answer is over once every computer with something due was asked in vain. */
    fun missed(ecu: EcuDefinition, now: Instant) {
        spare(ecu, now)
        silentEcus += ecu.id
        if (due(now, canListen = false).all { it.task.ecu?.id in silentEcus }) {
            silentRounds++
            silentEcus.clear()
        }
    }

    /** After three misses in a row, a silent computer is asked less and less. */
    private fun spare(ecu: EcuDefinition, now: Instant) {
        val state = health.getOrPut(ecu.id, ::EcuHealth)
        state.misses++
        state.lastMiss = now
        state.backOff = when {
            state.misses < MISSES_BEFORE_BACK_OFF -> Duration.ZERO
            state.backOff == Duration.ZERO -> FIRST_BACK_OFF
            else -> minOf(state.backOff * 2, LONGEST_BACK_OFF)
        }
    }

    /** The computer does not have this request: it is not asked again on this connection. */
    fun refused(poll: Poll) {
        task(poll).isUnsupported = true
        candidates = null
    }

    private fun task(poll: Poll): Task = tasks.first { (it.step as? PollStep.Ask)?.poll === poll }

    fun detected(ecu: EcuDefinition, detection: LayoutDetection) {
        layouts[ecu.id] = detection
        candidates = null
    }

    /** Entries of a request that describe the version of the computer that is fitted. */
    fun entries(poll: Poll): List<RequestDefinition> = poll.entries.filter(::isFitted)

    /** The bus is alive: rounds are counted again. Computers that stay silent are still spared. */
    fun restartRounds() {
        silentEcus.clear()
        silentRounds = 0
    }

    /** The van was asleep: past misses say nothing about now. */
    fun wokeUp() {
        restartRounds()
        health.clear()
    }

    /** Period at the current rate. */
    fun period(source: SignalSource): Duration = source.period.seconds * rate.factor

    private fun candidates(canListen: Boolean): List<Candidate> {
        val all = candidates ?: tasks.mapNotNull(::candidate).also { candidates = it }
        return if (canListen) all else all.filter { it.task.ecu != null }
    }

    private fun candidate(task: Task): Candidate? {
        val wanted = task.entries.filter { entry ->
            (entry !is RequestDefinition || isFitted(entry)) &&
                (entry.demand != Demand.VISIBLE || entry.signals.any { it.isWanted(demand) })
        }
        return if (task.isUnsupported || wanted.isEmpty()) null else Candidate(task, wanted.minOf(::period))
    }

    /** Until the version is known, an entry of any version is a reason to look for it. */
    private fun isFitted(entry: RequestDefinition): Boolean {
        val layout = entry.layout ?: return true
        val detection = layouts[entry.ecu] ?: return true
        return (detection as? LayoutDetection.Detected)?.layout?.id == layout
    }

    private fun due(now: Instant, canListen: Boolean): List<Candidate> =
        candidates(canListen).filter { remainingTime(it, now) == Duration.ZERO }

    private fun remainingTime(candidate: Candidate, now: Instant): Duration {
        val untilDue = remainingTime(candidate.task.lastStart, interval(candidate), now)
        val ecu = candidate.task.ecu ?: return maxOf(untilDue, remainingTime(lastListening, LISTENING_INTERVAL, now))
        val state = health[ecu.id] ?: return untilDue
        return maxOf(untilDue, remainingTime(state.lastMiss, state.backOff, now))
    }

    /** Nothing remains when [start] is in the future: the phone's clock was set back. */
    private fun remainingTime(start: Instant?, interval: Duration, now: Instant): Duration {
        val elapsed = start?.durationUntil(now) ?: return Duration.ZERO
        return if (elapsed.isNegative()) Duration.ZERO else (interval - elapsed).coerceAtLeast(Duration.ZERO)
    }

    /** Delay counted in periods. What was never asked comes first, in definition order. */
    private fun score(candidate: Candidate, now: Instant): Double {
        val lastStart = candidate.task.lastStart ?: return Double.POSITIVE_INFINITY
        val interval = interval(candidate)
        return (lastStart.durationUntil(now) - interval) / interval
    }

    private fun interval(candidate: Candidate): Duration =
        if (candidate.task.isUnanswered) minOf(candidate.period, RETRY_PERIOD) else candidate.period

    private companion object {
        const val NEARLY_AS_URGENT = 0.8
        const val MISSES_BEFORE_BACK_OFF = 3
        const val SILENT_ROUNDS = 3
        val FIRST_BACK_OFF = 5.seconds
        val LONGEST_BACK_OFF = 60.seconds
        val LISTENING_INTERVAL = 5.seconds
        val RETRY_PERIOD = 30.seconds
    }
}
