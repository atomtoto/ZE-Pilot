package com.atom.zepilot.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import java.util.UUID

/** What is shown about a recording without opening it. */
data class RecordingMetadata(
    val id: String,
    /** Given by the owner, null until then. */
    val name: String?,
    val start: Instant,
    /** Null when the file that said it was lost. */
    val variantId: String?,
    /** Made with the simulator. */
    val isDemo: Boolean,
    val summary: RecordingSummary,
) {
    /** Seconds. */
    val duration: Double get() = summary.duration
}

data class Recording(val metadata: RecordingMetadata, val table: RecordingTable)

/** A recording in progress. Its file is complete after each row. */
class ActiveRecording internal constructor(
    val id: String,
    private val writer: RecordingWriter,
    private val stream: FileOutputStream,
    private val onFinish: suspend (RecordingSummary) -> RecordingMetadata?,
    private val dispatcher: CoroutineDispatcher,
) {
    private val turn = Mutex()

    val start: Instant get() = writer.start

    /** The values to ask for while recording: give them to [VehicleMonitor.setDemand]. */
    val demand: Set<String> get() = writer.demand

    /** Figures so far. */
    val summary: RecordingSummary get() = writer.summary

    /** Call it at each change, or often, with the latest readings: it writes one row per second. */
    suspend fun record(readings: Map<String, Reading>, now: Instant) {
        turn.withLock { withContext(dispatcher) { writer.write(readings, now) } }
    }

    /** Null when the recording was deleted meanwhile. */
    suspend fun finish(): RecordingMetadata? = turn.withLock {
        withContext(dispatcher) { stream.close() }
        onFinish(writer.summary)
    }
}

/**
 * Recordings kept in [directory]: a CSV file with the values, and a JSON file with the metadata.
 *
 * The JSON file has no summary until the recording is finished. One that was cut short is
 * recognised by that, and completed from its rows.
 */
class RecordingStore(
    private val directory: File,
    private val definition: VehicleDefinition,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val turn = Mutex()
    private val activeIds = mutableSetOf<String>()

    suspend fun start(variant: VehicleVariant, isDemo: Boolean, now: Instant): ActiveRecording = locked {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
        val id = UUID.randomUUID().toString()
        val description = MetadataFile(id, null, now.toString(), null, variant.id, isDemo, null)
        write(description)
        val stream = FileOutputStream(rowsFile(id))
        val writer = RecordingWriter(definition, variant, now) { stream.write(it.toByteArray()) }
        activeIds += id
        ActiveRecording(id, writer, stream, { summary -> finish(id, summary) }, dispatcher)
    }

    /** Finished recordings, the newest first. Those cut short by a crash are completed. */
    suspend fun list(): List<RecordingMetadata> = locked {
        directory.listFiles().orEmpty()
            .filter { it.extension == ROWS }
            .map { it.nameWithoutExtension }
            .filter { it !in activeIds }
            .mapNotNull(::metadata)
            .sortedByDescending { it.start }
    }

    /** Null when the recording does not exist or cannot be read. */
    suspend fun load(id: String): Recording? = locked {
        val metadata = metadata(id) ?: return@locked null
        table(id)?.let { Recording(metadata, it) }
    }

    /** An empty name removes it. */
    suspend fun rename(id: String, name: String): RecordingMetadata? = locked {
        metadata(id)?.copy(name = name.trim().ifEmpty { null })?.also { write(MetadataFile.of(it)) }
    }

    suspend fun delete(id: String) = locked {
        activeIds -= id
        rowsFile(id).delete()
        metadataFile(id).delete()
        Unit
    }

    /** The CSV file, to share it. */
    fun file(id: String): File = rowsFile(id)

    private suspend fun finish(id: String, summary: RecordingSummary): RecordingMetadata? = locked {
        activeIds -= id
        // It can have been renamed while recording. Without a description, the rows give one.
        read(id)?.metadata(summary)?.also { write(MetadataFile.of(it)) } ?: metadata(id)
    }

    /** Null for a recording with neither a description nor a row. */
    private fun metadata(id: String): RecordingMetadata? {
        val description = read(id)
        description?.summary?.let { return description.metadata(it) }
        val table = table(id) ?: return null
        val recovered = description?.metadata(table.summary())
            ?: table.rows.firstOrNull()?.let { RecordingMetadata(id, null, it.date, null, false, table.summary()) }
        return recovered?.also {
            try {
                write(MetadataFile.of(it))
            } catch (_: IOException) {
                // The phone is full: it is completed again next time, and shown meanwhile.
            }
        }
    }

    private fun table(id: String): RecordingTable? {
        val file = rowsFile(id)
        return if (file.isFile) RecordingReader.parse(file.readText()) else null
    }

    private fun read(id: String): MetadataFile? {
        val file = metadataFile(id)
        if (!file.isFile) return null
        return try {
            json.decodeFromString<MetadataFile>(file.readText()).also { Instant.parse(it.start) }
        } catch (_: SerializationException) {
            null
        } catch (_: DateTimeException) {
            null
        }
    }

    /** Replaces the file in one step: a crash leaves the old one or the new one, never half of it. */
    private fun write(description: MetadataFile) {
        val temporary = File(directory, "${description.id}.tmp")
        temporary.writeText(json.encodeToString(MetadataFile.serializer(), description))
        if (!temporary.renameTo(metadataFile(description.id))) throw IOException("Cannot write ${description.id}")
    }

    private fun rowsFile(id: String) = File(directory, "$id.$ROWS")
    private fun metadataFile(id: String) = File(directory, "$id.json")

    private suspend fun <T> locked(action: suspend () -> T): T =
        turn.withLock { withContext(dispatcher) { action() } }

    private companion object {
        const val ROWS = "csv"
        val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }
    }
}

/** The JSON file, which has no [summary] until the recording is finished. */
@Serializable
private data class MetadataFile(
    val id: String,
    val name: String? = null,
    val start: String,
    val duration: Double? = null,
    val variant: String? = null,
    @SerialName("demo") val isDemo: Boolean = false,
    val summary: RecordingSummary? = null,
) {
    fun metadata(summary: RecordingSummary) =
        RecordingMetadata(id, name, Instant.parse(start), variant, isDemo, summary)

    companion object {
        fun of(metadata: RecordingMetadata) = with(metadata) {
            MetadataFile(id, name, start.toString(), duration, variantId, isDemo, summary)
        }
    }
}
