package com.atom.zepilot.core

import java.time.DateTimeException
import java.time.Instant

/** The content of a recording. */
data class RecordingTable(val columns: List<RecordingColumn>, val rows: List<RecordingRow>) {
    internal fun summary(): RecordingSummary =
        RecordingSummaryBuilder().apply { rows.forEach { add(it.elapsed, it.values) } }.build()
}

/** Reads back the CSV made by [RecordingWriter], even when the end of the file is missing. */
object RecordingReader {
    /** Null when the text is not a recording. Rows that are not whole are left out. */
    fun parse(text: String): RecordingTable? {
        val lines = Csv.parse(text)
        val header = lines.firstOrNull() ?: return null
        if (header.take(2) != listOf(RecordingWriter.TIME, RecordingWriter.ELAPSED)) return null
        val columns = header.drop(2).map { RecordingColumn.parse(it) ?: return null }
        return RecordingTable(columns, lines.drop(1).mapNotNull { row(it, columns) })
    }

    private fun row(fields: List<String>, columns: List<RecordingColumn>): RecordingRow? {
        if (fields.size != columns.size + 2) return null
        val date = try {
            Instant.parse(fields[0])
        } catch (_: DateTimeException) {
            return null
        }
        val elapsed = fields[1].toDoubleOrNull() ?: return null
        val values = columns.zip(fields.drop(2)).mapNotNull { (column, field) ->
            field.toDoubleOrNull()?.let { column.signalId to it }
        }
        return RecordingRow(date, elapsed, values.toMap())
    }
}
