package com.atom.zepilot.core

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Tells the engine what time it is.
 *
 * It is the wall clock on purpose: a monotonic clock stops while the phone sleeps, and a value read
 * before the sleep would then look recent. Waiting uses coroutine delays, which a test dispatcher
 * makes virtual, so a test replaces both and never waits for real.
 */
fun interface EngineClock {
    fun now(): Instant

    companion object {
        val System = EngineClock { Instant.now() }
    }
}

internal fun Instant.durationUntil(later: Instant): Duration = (later.toEpochMilli() - toEpochMilli()).milliseconds

internal operator fun Instant.plus(duration: Duration): Instant = plusMillis(duration.inWholeMilliseconds)
