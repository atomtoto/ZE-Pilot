package com.atom.zepilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class PollSchedulerTest {
    private val start = Instant.parse("2026-01-01T12:00:00Z")
    private val evc = Protocol.ecu("evc")
    private val lbc = Protocol.ecu("lbc")

    /** Runs the scheduler against a van that always answers, and returns what was asked and when. */
    private fun run(scheduler: PollScheduler, duration: Duration, stepTime: Duration, canListen: Boolean = false): List<Pair<Instant, PollStep>> {
        val steps = mutableListOf<Pair<Instant, PollStep>>()
        var now = start
        var selected: String? = null
        while (now < start + duration) {
            val step = scheduler.next(now, selected, canListen)
            if (step == null) {
                now = now + maxOf(scheduler.waitingTime(now, canListen)!!, 1.milliseconds)
                continue
            }
            steps += now to step
            scheduler.started(step, now)
            when (step) {
                is PollStep.Ask -> selected = step.poll.ecu.id.also { scheduler.answered(step.poll.ecu) }
                is PollStep.DetectLayout -> {
                    selected = step.ecu.id
                    val layout = step.ecu.layouts.first()
                    scheduler.detected(step.ecu, LayoutDetection.Detected(layout))
                }
                is PollStep.Listen -> selected = null
            }
            now = now + stepTime
        }
        return steps
    }

    private fun List<Pair<Instant, PollStep>>.sent(): List<String> =
        mapNotNull { (_, step) -> (step as? PollStep.Ask)?.poll?.let { "${it.ecu.id}.${it.send}" } }

    @Test
    fun asksWhatIsAlwaysWantedAndNothingElse() {
        val sent = run(PollScheduler(Protocol.definition), 30.seconds, 50.milliseconds).sent().toSet()
        val expected = Protocol.definition.requests.filter { it.demand != Demand.VISIBLE }.map { "${it.ecu}.${it.send}" }.toSet()
        // The first layout of the battery computer is the LG one here.
        assertEquals(expected, sent)
    }

    @Test
    fun keepsThePeriods() {
        val steps = run(PollScheduler(Protocol.definition), 60.seconds, 50.milliseconds)
        val counts = steps.sent().groupingBy { it }.eachCount()
        assertTrue("current: ${counts["evc.223204"]}", counts.getValue("evc.223204") in 50..60)
        assertTrue("voltage: ${counts["evc.223203"]}", counts.getValue("evc.223203") in 26..30)
        assertTrue("charge: ${counts["evc.222002"]}", counts.getValue("evc.222002") in 11..12)
        assertEquals("asked once, then every ten minutes", 1, counts["evc.2233D4"])
    }

    @Test
    fun theSlowRateAsksThreeTimesLess() {
        val scheduler = PollScheduler(Protocol.definition).apply { rate = RefreshRate.SLOW }
        val counts = run(scheduler, 60.seconds, 50.milliseconds).sent().groupingBy { it }.eachCount()
        assertTrue("${counts["evc.223204"]}", counts.getValue("evc.223204") in 18..20)
    }

    @Test
    fun aSlowAdapterStillServesEverything() {
        // One second for each request: far more is wanted than can be asked.
        val sent = run(PollScheduler(Protocol.definition), 300.seconds, 1.seconds).sent().groupingBy { it }.eachCount()
        val always = Protocol.definition.requests.filter { it.demand == Demand.ALWAYS && it.period <= 30 }
        for (request in always) {
            val count = sent["${request.ecu}.${request.send}"] ?: 0
            assertTrue("${request.id} was asked $count times", count >= 3)
        }
        assertTrue(sent.getValue("evc.223204") > sent.getValue("evc.222001"))
    }

    @Test
    fun visibleRequestsFollowTheScreen() {
        val scheduler = PollScheduler(Protocol.definition).apply { demand = setOf("climate.blower", "cell.5") }
        val sent = run(scheduler, 5.seconds, 50.milliseconds).sent()
        assertTrue("evc.2233A4" in sent)
        assertTrue("an element brings its array", "lbc.2141" in sent)
        assertFalse("the temperatures are not on screen", "lbc.2104" in sent)
        val withCells = PollScheduler(Protocol.definition).apply { demand = setOf("cell") }
        assertTrue(run(withCells, 5.seconds, 50.milliseconds).sent().containsAll(listOf("lbc.2141", "lbc.2142")))
    }

    @Test
    fun entriesWithTheSameRequestAreAskedOnce() {
        val scheduler = PollScheduler(Protocol.definition).apply { demand = setOf("climate.heaterWater") }
        val sent = run(scheduler, 10.seconds, 50.milliseconds).sent()
        assertEquals(1, sent.count { it == "evc.223307" })
    }

    @Test
    fun looksForTheLayoutBeforeAnythingElseOfThatComputer() {
        val steps = run(PollScheduler(Protocol.definition), 5.seconds, 50.milliseconds).map { it.second }
        val first = steps.indexOfFirst { (it as? PollStep.Ask)?.poll?.ecu?.id == "lbc" }
        val detection = steps.indexOf(PollStep.DetectLayout(lbc))
        assertTrue(detection in 0 until first)
        assertEquals(1, steps.count { it is PollStep.DetectLayout })
    }

    @Test
    fun anUnknownLayoutIsNotRead() {
        val scheduler = PollScheduler(Protocol.definition).apply {
            demand = setOf("lbc.soc", "module", "cell")
            detected(lbc, LayoutDetection.Unknown)
        }
        val sent = run(scheduler, 5.seconds, 50.milliseconds).sent().filter { it.startsWith("lbc.") }.toSet()
        assertEquals("only what is the same in every layout", setOf("lbc.2141", "lbc.2142", "lbc.2166"), sent)
    }

    @Test
    fun prefersTheSelectedComputerAmongEquals() {
        val scheduler = PollScheduler(Protocol.definition).apply { detected(lbc, LayoutDetection.Unknown) }
        val step = scheduler.next(start, selectedEcu = "cluster", canListen = false) as PollStep.Ask
        assertEquals("cluster", step.poll.ecu.id)
        assertEquals("evc", (scheduler.next(start, null, false) as PollStep.Ask).poll.ecu.id)
    }

    @Test
    fun listensAtMostEveryFiveSeconds() {
        val scheduler = PollScheduler(Protocol.definition).apply {
            demand = setOf("charge.status", "charge.pilotCurrent", "trip.recovered")
        }
        val listening = run(scheduler, 60.seconds, 50.milliseconds, canListen = true).filter { it.second is PollStep.Listen }
        assertEquals(setOf("654", "65B", "42E", "637"), listening.map { (it.second as PollStep.Listen).broadcast.frame }.toSet())
        for ((earlier, later) in listening.zipWithNext()) {
            assertTrue(earlier.first.durationUntil(later.first) >= 5.seconds)
        }
        assertTrue(run(PollScheduler(Protocol.definition), 20.seconds, 50.milliseconds).none { it.second is PollStep.Listen })
    }

    @Test
    fun aRefusedRequestIsNotAskedAgain() {
        val scheduler = PollScheduler(Protocol.definition)
        val poll = (scheduler.next(start, null, false) as PollStep.Ask).poll
        scheduler.refused(poll)
        assertFalse("evc.${poll.send}" in run(scheduler, 20.seconds, 50.milliseconds).sent())
    }

    /** One missed answer must not cost ten minutes. */
    @Test
    fun triesAgainSoonWhatWasNotAnswered() {
        val scheduler = PollScheduler(Protocol.definition)
        run(scheduler, 10.seconds, 50.milliseconds)
        val service = Protocol.definition.requests.first { it.id == "cluster.2119" }
        var missedAt: Instant? = null
        var askedAgainAt: Instant? = null
        var now = start + 10.seconds
        // The first question of the ten minutes was answered; this one is missed.
        while (askedAgainAt == null && now < start + 1300.seconds) {
            val step = scheduler.next(now, null, false)
            if (step == null) {
                now = now + maxOf(scheduler.waitingTime(now, false)!!, 1.milliseconds)
                continue
            }
            scheduler.started(step, now)
            val poll = (step as PollStep.Ask).poll
            if (poll.ecu.id != service.ecu || poll.send != service.send) continue
            if (missedAt == null) {
                missedAt = now
                scheduler.unanswered(poll)
            } else {
                askedAgainAt = now
            }
        }
        assertEquals(30.seconds, missedAt!!.durationUntil(askedAgainAt!!))
    }

    /** The van answers, even if it is not understood: it is not asleep. */
    @Test
    fun anUnclearAnswerEndsTheSilence() {
        val scheduler = PollScheduler(Protocol.definition)
        repeat(100) {
            scheduler.missed(evc, start)
            scheduler.missed(lbc, start)
            scheduler.answeredUnclearly(Protocol.ecu("cluster"), start)
        }
        assertFalse(scheduler.isVanSilent)
    }

    @Test
    fun aSilentComputerIsAskedLessAndLess() {
        val scheduler = PollScheduler(Protocol.definition)
        // Everything else is refused, so that only this computer remains.
        val attempts = mutableListOf<Instant>()
        var now = start
        while (now < start + 400.seconds) {
            val step = scheduler.next(now, null, false)
            if (step == null) {
                now = now + scheduler.waitingTime(now, false)!!
                continue
            }
            scheduler.started(step, now)
            val ecu = if (step is PollStep.Ask) step.poll.ecu else (step as PollStep.DetectLayout).ecu
            if (ecu.id == "evc") {
                attempts += now
                scheduler.missed(ecu, now)
            } else if (step is PollStep.Ask) {
                scheduler.refused(step.poll)
            } else {
                scheduler.detected(ecu, LayoutDetection.Unknown)
            }
        }
        val gaps = attempts.zipWithNext { a, b -> a.durationUntil(b).inWholeSeconds }
        assertEquals(listOf(0L, 0L, 5L, 10L, 20L, 40L, 60L, 60L, 60L, 60L), gaps.take(10))
    }

    @Test
    fun theVanIsSilentAfterThreeRoundsWithoutAnyAnswer() {
        val scheduler = PollScheduler(Protocol.definition)
        assertFalse(scheduler.isVanSilent)
        var now = start
        var requests = 0
        while (!scheduler.isVanSilent) {
            val step = checkNotNull(scheduler.next(now, null, false))
            scheduler.started(step, now)
            val ecu = if (step is PollStep.Ask) step.poll.ecu else (step as PollStep.DetectLayout).ecu
            scheduler.missed(ecu, now)
            now = now + 100.milliseconds
            requests++
        }
        assertEquals("three times each of the motor, battery and dashboard computers", 9, requests)
        scheduler.answered(evc)
        assertFalse(scheduler.isVanSilent)
    }

    @Test
    fun aClockSetBackDoesNotStopThePolling() {
        val scheduler = PollScheduler(Protocol.definition)
        run(scheduler, 10.seconds, 50.milliseconds)
        assertTrue(scheduler.next(start.minusSeconds(3600), null, false) is PollStep.Ask)
    }

    @Test
    fun nothingIsDueTwiceAtOnce() {
        val scheduler = PollScheduler(Protocol.definition).apply { detected(lbc, LayoutDetection.Unknown) }
        var step = scheduler.next(start, null, false)
        val seen = mutableSetOf<PollStep>()
        while (step != null) {
            assertTrue(seen.add(step))
            scheduler.started(step, start)
            step = scheduler.next(start, null, false)
        }
        assertNull(step)
        assertEquals(1.seconds, scheduler.waitingTime(start, false))
    }
}
