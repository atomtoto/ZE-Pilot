package com.atom.zepilot.core

/** What a line typed in the console turned out to be. */
sealed interface ConsoleInput {
    data class AdapterCommand(val command: String) : ConsoleInput
    data class VehicleRequest(val bytes: Bytes) : ConsoleInput
    data class Refused(val reason: ConsoleRefusal) : ConsoleInput
}

sealed interface ConsoleRefusal {
    data object Empty : ConsoleRefusal
    data object NotHex : ConsoleRefusal
    data object TooLong : ConsoleRefusal
    data class WritesToTheVan(val service: Int) : ConsoleRefusal
    data class ChangesTheAdapter(val command: String) : ConsoleRefusal
}

/**
 * Decides what the console may send: read requests to the van, and adapter commands that only ask
 * a question. Anything that would change the adapter's settings would also break the session.
 */
class ConsoleGuard(private val policy: RequestPolicy) {
    fun check(text: String): ConsoleInput {
        val line = text.filterNot { it.isWhitespace() }.uppercase()
        if (line.isEmpty()) return ConsoleInput.Refused(ConsoleRefusal.Empty)
        if (isAdapterQuestion(line)) return ConsoleInput.AdapterCommand(line)
        if (line.startsWith("AT") || line.startsWith("ST")) {
            return ConsoleInput.Refused(ConsoleRefusal.ChangesTheAdapter(line))
        }
        val bytes = Bytes.fromHex(line) ?: return ConsoleInput.Refused(ConsoleRefusal.NotHex)
        // That it writes says more than its length.
        if (!policy.isRead(bytes[0])) return ConsoleInput.Refused(ConsoleRefusal.WritesToTheVan(bytes[0]))
        if (bytes.size > RequestPolicy.MAXIMUM_LENGTH) return ConsoleInput.Refused(ConsoleRefusal.TooLong)
        policy.validateRead(bytes)
        return ConsoleInput.VehicleRequest(bytes)
    }

    companion object {
        private val ADAPTER_QUESTIONS = setOf(
            "ATI", "AT@1", "AT@2", "ATRV", "ATDP", "ATDPN", "ATIGN",
            "STI", "STDI", "STMFR", "STSN", "STVR",
        )

        internal fun isAdapterQuestion(command: String): Boolean = command in ADAPTER_QUESTIONS
    }
}
