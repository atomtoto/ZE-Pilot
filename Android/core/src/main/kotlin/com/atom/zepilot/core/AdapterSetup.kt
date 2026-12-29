package com.atom.zepilot.core

/**
 * The settings of the adapter: the initial ones, the computer it is pointed at, and how long it
 * waits. It remembers what was sent, because each command costs a round trip.
 */
internal class AdapterSetup(private val link: ElmLink) {
    @Volatile
    var info = AdapterInfo()
        private set

    /** Computer the adapter is pointed at, null when it must be pointed again. */
    @Volatile
    var selectedEcu: String? = null
        private set

    /**
     * Every setting is in place. A set-up that failed or was cancelled half-way must start again:
     * without `ATCAF0`, for one, the van would get other bytes than those that were checked.
     */
    var isReady = false
        private set

    private var isFlowControlReady = false
    private var waitsLonger = false

    /** Resets the adapter, sends every setting, then asks what it is. */
    suspend fun initialize(): AdapterInfo = try {
        try {
            resetAndConfigure()
        } catch (_: ElmError.AdapterRestarted) {
            // One that is just waking up can greet twice, the second time in the middle of its settings.
            resetAndConfigure()
        }
    } catch (error: ElmError) {
        val isHopeless = error is ElmError.Timeout || error is ElmError.AdapterRestarted || error is ElmError.Failed
        throw if (isHopeless) ElmError.AdapterSilent() else error
    }

    private suspend fun resetAndConfigure(): AdapterInfo {
        isReady = false
        selectedEcu = null
        isFlowControlReady = false
        waitsLonger = false
        reset()
        return configure().also { isReady = true }
    }

    private suspend fun configure(): AdapterInfo {
        val refused = mutableListOf<String>()
        suspend fun optional(command: String): Boolean = link.accepts(command).also { if (!it) refused += command }
        suspend fun question(command: String): String? = link.ask(command).also { if (it == null) refused += command }

        apply("ATE0")
        apply("ATL0")
        optional("ATS0")
        apply("ATH1")
        optional("ATAL")
        val addsLengthByte = adapterFormats()
        if (addsLengthByte) refused += BARE_FRAMING
        optional("ATAT1")
        optional(NORMAL_WAIT)
        apply("ATSP6")

        val version = link.ask("ATI") ?: throw ElmError.AdapterUnsupported("ATI")
        val description = question("AT@1")
        val stn = question("STI")
        val stnDevice = question("STDI")
        val voltage = question("ATRV")
        info = AdapterInfo(
            elmVersion = version,
            deviceDescription = stnDevice ?: description,
            stn = stn,
            voltage = voltage?.let(::voltage),
            refusedCommands = refused.toList(),
            supportsFlowControlSetup = info.supportsFlowControlSetup,
            supportsMonitoring = info.supportsMonitoring,
            addsLengthByte = addsLengthByte,
        )
        return info
    }

    /**
     * Whether the adapter puts the length in front of a request by itself, because it cannot be told
     * not to. Any other answer than a clear one is an error: with a wrong guess the van would get
     * other bytes than those that were checked.
     */
    private suspend fun adapterFormats(): Boolean = when (link.set(BARE_FRAMING)) {
        ElmLink.SettingOutcome.ACCEPTED -> false
        ElmLink.SettingOutcome.REFUSED -> true
        ElmLink.SettingOutcome.UNCLEAR -> throw ElmError.AdapterUnsupported(BARE_FRAMING)
    }

    /** Full reset, or the warm one for the adapters that do not know or survive the first. */
    private suspend fun reset() {
        var isRefused = false
        for (command in ElmLink.RESETS) {
            try {
                if (!link.isUnknown(link.reset(command), command)) return
                isRefused = true
            } catch (_: ElmError.Timeout) {
                continue
            }
        }
        throw if (isRefused) ElmError.AdapterUnsupported("ATZ") else ElmError.AdapterSilent()
    }

    /** Points the adapter at a computer: who to write to, who to listen to, and how to answer long replies. */
    suspend fun select(ecu: EcuDefinition) {
        if (selectedEcu == ecu.id) return
        selectedEcu = null
        apply("ATSH${ecu.tx}")
        apply("ATCRA${ecu.rx}")
        if (info.supportsFlowControlSetup) {
            isFlowControlReady = link.accepts("ATFCSH${ecu.tx}") &&
                (isFlowControlReady || (link.accepts("ATFCSD300000") && link.accepts("ATFCSM1")))
            if (!isFlowControlReady) info = info.copy(supportsFlowControlSetup = false)
        }
        selectedEcu = ecu.id
    }

    /**
     * Makes sure that the adapter still sends the bytes as they are, and points it again. Had it
     * restarted without a word, it would take the length byte of a request for a service.
     */
    suspend fun confirmFraming() {
        selectedEcu = null
        apply(BARE_FRAMING)
    }

    /**
     * Lets every frame through, or only those of the id [frame]. False when the adapter does not
     * take the filter: its silence would not mean that the van sleeps.
     */
    suspend fun listenTo(frame: Int?): Boolean {
        selectedEcu = null
        if (frame != null) return link.accepts("ATCRA${formatCanId(frame)}")
        return link.accepts("ATAR") || link.accepts("ATCRA")
    }

    fun monitoringIsRefused() {
        info = info.copy(supportsMonitoring = false)
    }

    /** How long the adapter waits for the van: a computer that asked for time needs more. */
    suspend fun setPatience(isPatient: Boolean) {
        if (waitsLonger == isPatient || NORMAL_WAIT in info.refusedCommands) return
        // Noted before a longer wait is set: cancelled half-way, the adapter still gets its normal one back.
        if (isPatient) waitsLonger = true
        link.accepts(if (isPatient) LONG_WAIT else NORMAL_WAIT)
        waitsLonger = isPatient
    }

    suspend fun readVoltage(): Double? = link.ask("ATRV")?.let(::voltage)

    /**
     * Sends a setting the engine cannot do without. Once the adapter is set up, an unclear answer
     * means that it is no longer in the state it was left in: it is set up again, not given up.
     */
    private suspend fun apply(command: String) {
        val outcome = link.set(command)
        if (outcome == ElmLink.SettingOutcome.ACCEPTED) return
        if (outcome == ElmLink.SettingOutcome.REFUSED || !isReady) throw ElmError.AdapterUnsupported(command)
        isReady = false
        throw ElmError.AdapterRestarted()
    }

    private fun voltage(text: String): Double? = VOLTAGE.find(text)?.value?.toDoubleOrNull()

    private companion object {
        const val BARE_FRAMING = "ATCAF0"
        const val NORMAL_WAIT = "ATST32"
        const val LONG_WAIT = "ATSTFF"
        val VOLTAGE = Regex("\\d+(\\.\\d+)?")
    }
}
