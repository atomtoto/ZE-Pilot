package com.atom.zepilot.core

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Carries out the steps chosen by [scheduler] and publishes what they give. */
internal class PollRunner(
    private val session: ElmSession,
    private val definition: VehicleDefinition,
    private val scheduler: PollScheduler,
    private val latest: LatestReadings,
    private val clock: EngineClock,
    private val publish: (MonitorEvent) -> Unit,
) {
    private val answeringEcus = mutableSetOf<String>()

    /** Does one step. Returns how long to wait when there was nothing to do. */
    suspend fun runNext(): Duration? {
        val now = clock.now()
        val canListen = session.info.supportsMonitoring
        val step = scheduler.next(now, session.selectedEcu, canListen)
            ?: return scheduler.waitingTime(now, canListen) ?: IDLE
        scheduler.started(step, now)
        when (step) {
            is PollStep.Ask -> ask(step.poll)
            is PollStep.DetectLayout -> detectLayout(step.ecu)
            is PollStep.Listen -> listen(step.broadcast)
        }
        return null
    }

    private suspend fun ask(poll: Poll) {
        val reply = answerOrNull { session.request(poll.ecu, poll.send) }
        if (reply == null) {
            scheduler.unanswered(poll)
            return scheduler.missed(poll.ecu, clock.now())
        }
        answered(poll.ecu)
        val entries = scheduler.entries(poll)
        when (reply) {
            is DiagnosticReply.Positive -> publish(
                // A length no entry expects is another layout: its bytes mean nothing here.
                entries.flatMap { readings(it, reply.data) }
                    .ifEmpty { empty(entries, ReadingStatus.INVALID, reply.data) },
            )
            is DiagnosticReply.Negative -> if (reply.code.meansUnsupported) {
                scheduler.refused(poll)
                publish(empty(entries, ReadingStatus.UNSUPPORTED))
            } else {
                publish(empty(entries, ReadingStatus.INVALID))
            }
            DiagnosticReply.Mismatch, DiagnosticReply.Pending -> scheduler.unanswered(poll)
        }
    }

    private suspend fun detectLayout(ecu: EcuDefinition) {
        val detection = session.layout(ecu)
        if (detection == LayoutDetection.NoAnswer) return scheduler.missed(ecu, clock.now())
        if (detection == LayoutDetection.Inconclusive) return scheduler.answeredUnclearly(ecu, clock.now())
        answered(ecu)
        scheduler.detected(ecu, detection)
        publish(MonitorEvent.Layout(ecu.id, (detection as? LayoutDetection.Detected)?.layout?.id))
    }

    private suspend fun listen(broadcast: BroadcastDefinition) {
        val frames = try {
            session.listen(broadcast.canId, LISTENING_TIME)
        } catch (error: ElmError) {
            if (error.isLost) throw error
            // Nothing heard: it is listened to again after its period, not at once.
            emptyList()
        }
        frames.lastOrNull()?.let { publish(readings(broadcast, it.data)) }
    }

    private fun answered(ecu: EcuDefinition) {
        scheduler.answered(ecu)
        if (answeringEcus.add(ecu.id)) publish(MonitorEvent.EcuAnswered(ecu.id))
    }

    private fun publish(readings: List<Reading>) {
        if (readings.isNotEmpty()) publish(MonitorEvent.Readings(latest.add(readings)))
    }

    private fun readings(source: SignalSource, data: Bytes): List<Reading> {
        val date = clock.now()
        val freshness = Reading.freshness(scheduler.period(source))
        return SignalDecoder.decode(source, data).map {
            val status = if (it.isValid) ReadingStatus.VALID else ReadingStatus.INVALID
            Reading(it.signalId, it.value, it.text, it.raw, date, status, freshness)
        }
    }

    /** Readings that say why there is no value. */
    private fun empty(entries: List<RequestDefinition>, status: ReadingStatus, raw: Bytes = Bytes.EMPTY): List<Reading> {
        val date = clock.now()
        return entries.flatMap { it.signals }.flatMap { it.elementIds }.distinct()
            .map { Reading(it, raw = raw, date = date, status = status, freshFor = Duration.ZERO) }
    }

    private companion object {
        val LISTENING_TIME = 700.milliseconds
        val IDLE = 1.seconds
    }
}
