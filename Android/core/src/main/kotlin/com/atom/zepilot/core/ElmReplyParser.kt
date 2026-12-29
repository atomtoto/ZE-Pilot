package com.atom.zepilot.core

/**
 * Reads what an ELM327 or one of its many copies writes before the prompt.
 *
 * Copies ignore settings, glue messages together and leave stray bytes, so nothing here relies on
 * the echo, spaces or line feeds being off as asked.
 */
object ElmReplyParser {
    /** [command] is what was sent: it tells an echo from an answer, and text from frames. */
    fun parse(text: String, command: String? = null): ElmReply {
        val sent = command?.compact()
        val lines = lines(text, sent)
        val failure = lines.firstNotNullOfOrNull(::failure)
        if (failure != null) return ElmReply.Failure(failure, lines.mapNotNull(::frame))
        if (sent != null && (sent.startsWith("AT") || sent.startsWith("ST"))) return ElmReply.Text(lines)

        val frames = lines.mapNotNull(::frame)
        if (frames.isNotEmpty()) return ElmReply.Frames(frames)
        return payload(lines) ?: ElmReply.Text(lines)
    }

    /** Only the readable frames, for listening, where a truncated last line is normal. */
    internal fun frames(text: String): List<CanFrame> = lines(text, null).mapNotNull(::frame)

    private fun lines(text: String, sent: String?): List<String> = text
        .replace("\u0000", "")
        .split('\r', '\n')
        .map { line -> line.replace(PROGRESS, "").trim() }
        .map { line -> if (sent != null && line.compact() == sent) "" else line }
        .filter { it.isNotEmpty() }

    private fun String.compact() = filterNot { it.isWhitespace() }.uppercase()

    private fun failure(line: String): ElmFailure? {
        val compact = line.compact()
        if (compact.endsWith("?")) return ElmFailure.UNKNOWN_COMMAND
        if (INTERNAL_ERROR.containsMatchIn(compact)) return ElmFailure.INTERNAL_ERROR
        return MESSAGES.firstOrNull { (message, _) -> compact.contains(message) }?.second
    }

    /** An odd number of digits is a 3-digit id and whole bytes; an even one an 8-digit id. */
    private fun frame(line: String): CanFrame? {
        val digits = line.compact()
        if (!digits.isHex()) return null
        val idLength = when {
            digits.length % 2 == 1 && digits.length in 5..19 -> 3
            digits.length % 2 == 0 && digits.length in 10..24 && digits[0] in "01" -> 8
            else -> return null
        }
        val data = Bytes.fromHex(digits.substring(idLength)) ?: return null
        return CanFrame(digits.substring(0, idLength).toInt(16), data)
    }

    /** The form without ids: one message on a line, or a length then numbered lines. */
    private fun payload(lines: List<String>): ElmReply.Payload? {
        val messages = mutableListOf<Bytes>()
        var isComplete = true
        var index = 0
        while (index < lines.size) {
            val line = lines[index++].compact()
            if (line.length == 3 && line.isHex()) {
                var segments = Bytes.EMPTY
                var number = 0
                while (index < lines.size) {
                    val segment = segment(lines[index], number) ?: break
                    segments += segment
                    number = (number + 1) and 0xF
                    index++
                }
                val length = line.toInt(16)
                isComplete = isComplete && segments.size >= length
                messages += segments.slice(0, minOf(length, segments.size))
            } else {
                Bytes.fromHex(line)?.let { messages += it }
            }
        }
        return if (messages.isEmpty()) null else ElmReply.Payload(messages, isComplete)
    }

    /** Bytes of the line `<number>: ...`, null when it is another line or another number. */
    private fun segment(line: String, number: Int): Bytes? {
        val (label, digits) = line.compact().split(':').takeIf { it.size == 2 } ?: return null
        return if (label.isNotEmpty() && label.isHex() && label.toInt(16) == number) Bytes.fromHex(digits) else null
    }

    private val PROGRESS = Regex("SEARCHING\\.*|BUS INIT:?\\s*\\.*\\s*OK", RegexOption.IGNORE_CASE)
    private val INTERNAL_ERROR = Regex("ERR\\d\\d")

    /** Written without spaces, since some copies drop them. */
    private val MESSAGES = listOf(
        "UNABLETOCONNECT" to ElmFailure.UNABLE_TO_CONNECT,
        "NODATA" to ElmFailure.NO_DATA,
        "CANERROR" to ElmFailure.CAN_ERROR,
        "BUSBUSY" to ElmFailure.BUS_BUSY,
        "BUSERROR" to ElmFailure.BUS_ERROR,
        "FBERROR" to ElmFailure.FEEDBACK_ERROR,
        "DATAERROR" to ElmFailure.DATA_ERROR,
        "BUFFERFULL" to ElmFailure.BUFFER_FULL,
        "FCRXTIMEOUT" to ElmFailure.FLOW_CONTROL_TIMEOUT,
        "RXERROR" to ElmFailure.RX_ERROR,
        "STOPPED" to ElmFailure.STOPPED,
        "LVRESET" to ElmFailure.LOW_VOLTAGE_RESET,
        "ACTALERT" to ElmFailure.ACTIVITY_ALERT,
        "LPALERT" to ElmFailure.LOW_POWER_ALERT,
        "OUTOFMEMORY" to ElmFailure.OUT_OF_MEMORY,
        "UARTRXOVERFLOW" to ElmFailure.UART_OVERFLOW,
        "BUSINIT" to ElmFailure.BUS_INIT_ERROR,
    )
}
