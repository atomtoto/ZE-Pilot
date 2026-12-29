package com.atom.zepilot.core

/** RFC 4180 text: commas, CRLF, and quotes only where they are needed. */
internal object Csv {
    const val LINE_END = "\r\n"

    fun line(fields: List<String>): String = fields.joinToString(",", postfix = LINE_END, transform = ::quoted)

    private fun quoted(field: String): String =
        if (field.any { it in ",\"\r\n" }) "\"" + field.replace("\"", "\"\"") + "\"" else field

    /**
     * Complete lines only: a last line without its end was cut short, and its last number could be
     * wrong without looking wrong.
     */
    fun parse(text: String): List<List<String>> {
        val lines = mutableListOf<List<String>>()
        var fields = mutableListOf<String>()
        val field = StringBuilder()
        var isQuoted = false
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            when {
                isQuoted && char == '"' && text.getOrNull(index) == '"' -> {
                    field.append('"')
                    index++
                }
                char == '"' -> isQuoted = !isQuoted
                isQuoted -> field.append(char)
                char == ',' -> {
                    fields += field.toString()
                    field.setLength(0)
                }
                char == '\n' -> {
                    fields += field.toString()
                    field.setLength(0)
                    lines += fields
                    fields = mutableListOf()
                }
                char != '\r' -> field.append(char)
            }
        }
        return lines
    }
}
