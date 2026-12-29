package com.atom.zepilot.core

/** Masks a vehicle identification number wherever it can appear in an answer. */
internal object LogRedaction {
    private const val LENGTH = 17
    private const val MASK = '*'

    /** Has a letter that is not a hexadecimal digit, which tells it from a frame of the same length. */
    private val NUMBER = Regex("(?<![A-Z0-9])(?=[A-Z0-9]*[G-Z])[A-Z0-9]{$LENGTH}(?![A-Z0-9])", RegexOption.IGNORE_CASE)
    private val DATA_LINE = Regex("([0-9A-F]:)?[0-9A-F ]+", RegexOption.IGNORE_CASE)

    /** Digits left at the start of a frame: its id and the byte that says what kind of frame it is. */
    private const val KEPT_DIGITS = 5

    /** [isPrivate] when the request itself is known to ask for the number. */
    fun redact(answer: List<AdapterLogEntry>, isPrivate: Boolean): List<AdapterLogEntry> {
        val hidesData = isPrivate || holdsNumber(answer)
        return answer.map { entry ->
            val text = entry.text.replace(NUMBER, MASK.toString().repeat(LENGTH))
            entry.copy(text = if (hidesData && DATA_LINE.matches(text)) maskData(text) else text)
        }
    }

    /** The same number can come from another computer, asked from the console. */
    private fun holdsNumber(answer: List<AdapterLogEntry>): Boolean {
        var run = 0
        for (frame in ElmReplyParser.frames(answer.joinToString("\r") { it.text })) {
            val control = frame.data.getOrNull(0) ?: continue
            val payloadStart = if (control shr 4 == 1) 2 else 1
            for (index in payloadStart until frame.data.size) {
                val char = frame.data[index].toChar()
                run = if (char in 'A'..'Z' || char in '0'..'9') run + 1 else 0
                if (run == LENGTH) return true
            }
        }
        return false
    }

    private fun maskData(line: String): String {
        var kept = if (':' in line) 0 else KEPT_DIGITS
        val label = line.substringBefore(':', missingDelimiterValue = "")
        return line.mapIndexed { index, char ->
            when {
                label.isNotEmpty() && index <= label.length -> char
                char == ' ' -> char
                kept > 0 -> char.also { kept-- }
                else -> MASK
            }
        }.joinToString("")
    }
}
