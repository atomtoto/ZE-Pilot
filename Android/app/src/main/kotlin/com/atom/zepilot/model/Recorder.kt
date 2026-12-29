package com.atom.zepilot.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.atom.zepilot.core.ActiveRecording
import com.atom.zepilot.core.EngineClock
import com.atom.zepilot.core.Reading
import com.atom.zepilot.core.Recording
import com.atom.zepilot.core.RecordingMetadata
import com.atom.zepilot.core.RecordingStore
import com.atom.zepilot.core.RecordingSummary
import com.atom.zepilot.core.VehicleVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

/** Records the live values, one row per second, and keeps the list of recordings. */
class Recorder(
    private val store: RecordingStore,
    private val scope: CoroutineScope,
    private val clock: EngineClock,
    private val demand: DemandRegistry,
    private val readings: () -> Map<String, Reading>,
) {
    /** What is shown while a recording runs. */
    data class Progress(val start: Instant, val elapsedSeconds: Long, val summary: RecordingSummary)

    /** Null when nothing is being recorded. */
    var progress: Progress? by mutableStateOf(null)
        private set

    val isRecording: Boolean get() = progress != null

    /** Finished recordings, the newest first. Null until they are read from the phone. */
    var recordings: List<RecordingMetadata>? by mutableStateOf(null)
        private set

    /** The phone could not write. What was written before that stays in the list. */
    var hasFailed: Boolean by mutableStateOf(false)
        private set

    /** In the background the van is not read, so there is nothing to write. */
    var isPaused = false

    private var job: Job? = null

    init {
        scope.launch { reload() }
    }

    fun start(variant: VehicleVariant, isDemo: Boolean) {
        if (isRecording) return
        hasFailed = false
        val start = clock.now()
        progress = Progress(start, 0, RecordingSummary())
        val previous = job
        job = scope.launch {
            previous?.join()
            try {
                val recording = store.start(variant, isDemo, start)
                demand.set(this@Recorder, recording.demand)
                follow(recording)
            } catch (_: IOException) {
                hasFailed = true
            } finally {
                // Another recording may be waiting for this one to end.
                if (job === coroutineContext.job) progress = null
                demand.remove(this@Recorder)
                withContext(NonCancellable) { reload() }
            }
        }
    }

    private suspend fun follow(recording: ActiveRecording) {
        try {
            while (true) {
                if (!isPaused) {
                    val now = clock.now()
                    recording.record(readings(), now)
                    progress = Progress(recording.start, (now.epochSecond - recording.start.epochSecond), recording.summary)
                }
                delay(STEP)
            }
        } finally {
            withContext(NonCancellable) { recording.finish() }
        }
    }

    fun stop() {
        if (!isRecording) return
        job?.cancel()
        progress = null
    }

    /** The owner has read that the phone could not write: it is said once. */
    fun forgetFailure() {
        hasFailed = false
    }

    private suspend fun reload() {
        recordings = store.list()
    }

    /** Null when the recording cannot be read. */
    suspend fun load(id: String): Recording? = store.load(id)

    fun rename(id: String, name: String) {
        scope.launch {
            hasFailed = false
            try {
                store.rename(id, name)
            } catch (_: IOException) {
                hasFailed = true
            }
            reload()
        }
    }

    fun delete(id: String) {
        scope.launch {
            store.delete(id)
            reload()
        }
    }

    fun file(id: String): File = store.file(id)

    private companion object {
        /** Shorter than the second of a row, so that none is missed. */
        val STEP = 500.milliseconds
    }
}
