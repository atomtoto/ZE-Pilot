package com.atom.zepilot.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.atom.zepilot.core.Reading
import com.atom.zepilot.core.ReadingStatus
import java.time.Duration
import java.time.Instant

/** One number of the last minutes. After [end] it said nothing about the present any more. */
data class Sample(val date: Instant, val end: Instant, val value: Double)

/**
 * The last reading of one signal. Each signal has its own store, so that a value that changes
 * redraws only what shows it.
 */
class SignalStore(val id: String) {
    var reading: Reading? by mutableStateOf(null)
        private set

    /** Only then may the value be shown as the present one. */
    var isFresh: Boolean by mutableStateOf(false)
        private set

    /** The van gave this value at least once on this connection. */
    var hasAnswered: Boolean by mutableStateOf(false)
        private set

    /** The present value, null when it is unknown or too old. */
    val value: Double? get() = if (isFresh) reading?.value else null
    val text: String? get() = if (isFresh) reading?.text else null

    private val samples = ArrayDeque<Sample>()

    /** Numbers of the last ten minutes, oldest first. Follows [reading]. */
    val history: List<Sample> get() = if (reading == null) emptyList() else samples.toList()

    internal fun update(new: Reading, now: Instant) {
        val value = new.value
        if (new.status == ReadingStatus.VALID && value != null) {
            samples.addLast(Sample(now, now.plusMillis(new.freshFor.inWholeMilliseconds), value))
        }
        while (samples.isNotEmpty() && samples.first().date < now - HISTORY) samples.removeFirst()
        reading = new
        isFresh = new.isFresh(now)
        if (isFresh) hasAnswered = true
    }

    internal fun refresh(now: Instant) {
        if (isFresh) isFresh = reading?.isFresh(now) == true
    }

    internal fun clear() {
        samples.clear()
        reading = null
        isFresh = false
        hasAnswered = false
    }

    companion object {
        val HISTORY: Duration = Duration.ofMinutes(10)
    }
}

/** The stores of every signal and of every element of an array, made when first asked for. */
class SignalStores {
    private val stores = mutableMapOf<String, SignalStore>()

    operator fun get(id: String): SignalStore = stores.getOrPut(id) { SignalStore(id) }

    internal fun update(readings: List<Reading>, now: Instant) = readings.forEach { get(it.signalId).update(it, now) }

    /** Values grow old without anything happening. */
    internal fun refresh(now: Instant) = stores.values.forEach { it.refresh(now) }

    internal fun clear() = stores.values.forEach(SignalStore::clear)
}
