package com.atom.zepilot.core

/**
 * Checks a definition file before anything is built from it. The first problem found is thrown as a
 * [DefinitionError] that names the entry, so that a mistake in the data is caught by the tests and
 * not in the van.
 */
internal class DefinitionValidator(private val file: DefinitionFile) {
    private val variantIds = file.variants.map { it.id }.toSet()
    private val sourceIds = file.sources.map { it.id }.toSet()
    private val ecus = file.ecus.associateBy { it.id }

    fun validate() {
        check(file.schema == SCHEMA) { "schema ${file.schema} is not supported, expected $SCHEMA" }
        val policy = readPolicy()
        unique("variant", file.variants.map { it.id })
        VARIANTS.forEach { id -> check(id in variantIds) { "variant $id is missing" } }
        unique("source", file.sources.map { it.id })
        unique("computer", file.ecus.map { it.id })
        unique("layout", file.ecus.flatMap { ecu -> ecu.layouts.map { it.id } })
        unique("request", file.requests.map { it.id } + file.broadcasts.map { it.id })

        file.variants.forEach { variant ->
            check(variant.usableEnergy > 0 && variant.cells > 0) { "variant ${variant.id} has no battery size" }
            knownSources(variant.sources, "variant ${variant.id}")
        }
        file.ecus.forEach { validate(it, policy) }
        file.requests.forEach { validate(it, policy) }
        file.broadcasts.forEach { broadcast ->
            check(isCanId(broadcast.frame)) { "${broadcast.id}: \"${broadcast.frame}\" is not a CAN id" }
            validateSource(broadcast)
        }
        validateIdentification(policy)
        validateClearChecks()
        validateTwins()
        validateFaultNames()
    }

    private fun readPolicy(): RequestPolicy {
        val services = file.policy.readServices
        for (service in services) {
            check(service.size == 1 && service[0] in RequestPolicy.READ_SERVICES) {
                "policy: ${service.hex} is not a read service"
            }
        }
        return RequestPolicy(services.map { it[0] }.toSet(), file.ecus)
    }

    private fun validate(ecu: EcuDefinition, policy: RequestPolicy) {
        val place = "computer ${ecu.id}"
        check(isCanId(ecu.tx)) { "$place: \"${ecu.tx}\" is not a CAN id" }
        check(isCanId(ecu.rx)) { "$place: \"${ecu.rx}\" is not a CAN id" }
        ecu.faults?.let { validate(it, place, policy) }
        for (layout in ecu.layouts) {
            val layoutPlace = "layout ${layout.id}"
            check(layout.probes.isNotEmpty()) { "$layoutPlace has no probe" }
            for (probe in layout.probes) {
                readOnly(probe.send, layoutPlace, policy)
                check(probe.minimumLength >= 0 && probe.minimumLength <= (probe.maximumLength ?: Int.MAX_VALUE)) {
                    "$layoutPlace: impossible lengths for probe ${probe.send}"
                }
                check(probe.offset >= 0) { "$layoutPlace: negative offset for probe ${probe.send}" }
            }
            layout.faults?.let { validate(it, layoutPlace, policy) }
        }
    }

    private fun validate(faults: FaultsDefinition, place: String, policy: RequestPolicy) {
        readOnly(faults.send, "$place faults", policy)
        faults.fallback?.let { readOnly(it.send, "$place fault fallback", policy) }
        faults.clear?.let {
            check(it == RequestPolicy.CLEAR_ALL_FAULTS) { "$place: ${it.hex} is not the allowed fault clearing" }
        }
        for (detail in faults.details) {
            check(detail.record.size == 1 && detail.length in 1..4) { "$place: malformed fault record ${detail.record}" }
        }
    }

    private fun validate(request: RequestDefinition, policy: RequestPolicy) {
        val ecu = ecus[request.ecu] ?: fail("request ${request.id}: unknown computer \"${request.ecu}\"")
        check(request.layout == null || ecu.layout(request.layout) != null) {
            "request ${request.id}: \"${request.layout}\" is not a layout of ${request.ecu}"
        }
        readOnly(request.send, "request ${request.id}", policy)
        validateSource(request)
    }

    private fun validateSource(source: SignalSource) {
        val place = source.id
        val maximum = source.maximumLength
        check(source.minimumLength > 0 && (maximum == null || maximum >= source.minimumLength)) {
            "$place: impossible lengths"
        }
        check(source.period > 0) { "$place: the period must be positive" }
        check(source.signals.isNotEmpty()) { "$place has no signal" }
        source.signals.forEach { validate(it, "$place, signal ${it.id}", source.minimumLength) }
    }

    private fun validate(signal: SignalDefinition, place: String, available: Int) {
        val lengths = if (signal.kind == SignalKind.TEXT) 1..available else 1..4
        check(signal.offset >= 0 && signal.length in lengths) { "$place: impossible position" }
        val count = signal.count ?: 1
        check(count > 0 && (signal.count == null || (signal.stride ?: 0) > 0)) { "$place: malformed array" }
        check(signal.elementOffset(count - 1) + signal.length <= available) {
            "$place reads past the $available bytes that are always there"
        }
        check(signal.firstBit >= 0 && signal.bitCount > 0 && signal.firstBit + signal.bitCount <= signal.length * 8) {
            "$place: bits outside of its bytes"
        }
        check(signal.scale != 0.0) { "$place: the scale is zero" }
        check((signal.kind == SignalKind.STATE) == signal.states.isNotEmpty()) { "$place: states and kind disagree" }
        val unknown = signal.evidence.keys - variantIds
        check(unknown.isEmpty()) { "$place: evidence for unknown variant ${unknown.first()}" }
        knownSources(signal.sources, place)
    }

    private fun validateIdentification(policy: RequestPolicy) {
        val identification = file.identification
        readOnly(identification.send, "identification", policy)
        for (field in identification.fields) {
            check(field.offset >= 0 && field.length > 0 && field.offset + field.length <= identification.minimumLength) {
                "identification field ${field.id} is outside of the answer"
            }
        }
        knownSources(identification.sources, "identification")
    }

    private fun validateClearChecks() {
        // Read on the spot, without looking for the version of the computer first.
        val readable = file.requests.filter { it.layout == null }.flatMap { it.signals }
            .filterNot { it.isArray }.map { it.id }.toSet()
        for (condition in file.clearFaults.checks) {
            check(condition.signal in readable) { "clearFaults: \"${condition.signal}\" cannot be requested" }
            check((condition.equalTo != null) != condition.oneOf.isNotEmpty()) {
                "clearFaults: ${condition.signal} needs either equals or oneOf"
            }
        }
        check(file.clearFaults.checks.any { it.signal == SignalIds.SPEED }) {
            "clearFaults: the speed must be checked"
        }
        knownSources(file.clearFaults.sources, "clearFaults")
    }

    /** Two values may stand for each other only if they measure the same thing. */
    private fun validateTwins() {
        unique("twin", file.twins.flatMap { it.signals })
        // Each one is named after its computer when they differ.
        val requested = file.requests.flatMap { it.signals }.groupBy { it.id }
        for (twin in file.twins) {
            val place = "twins ${twin.signals.joinToString()}"
            check(twin.signals.size == 2 && twin.tolerance >= 0) { "$place: two values and a tolerance are needed" }
            val found = twin.signals.map { requested[it] ?: fail("$place: each must be asked to a computer") }
            check(found.flatten().map { it.unit }.toSet().size == 1) { "$place: the units differ" }
        }
    }

    private fun validateFaultNames() {
        for (entry in file.faultNames.entries) {
            val place = "fault name \"${entry.name.en}\""
            val ecu = ecus[entry.ecu] ?: fail("$place: unknown computer \"${entry.ecu}\"")
            check(entry.layout == null || ecu.layout(entry.layout) != null) { "$place: unknown layout \"${entry.layout}\"" }
            val single = entry.code != null && entry.from == null && entry.to == null
            val range = entry.code == null && entry.from != null && entry.to != null
            check(single || range) { "$place needs either a code or a range" }
            check(listOfNotNull(entry.code, entry.from, entry.to).all { it.size == 2 }) { "$place: a code has two bytes" }
            check(entry.codes.first <= entry.codes.last) { "$place: the range is backwards" }
        }
        for (type in file.failureTypes.keys) {
            check(type.length == 2 && type.isHex()) { "failure type \"$type\" is not one byte" }
        }
        knownSources(file.faultNames.sources, "faultNames")
    }

    private fun readOnly(bytes: Bytes, place: String, policy: RequestPolicy) {
        try {
            policy.validateRead(bytes)
        } catch (error: NotReadOnly) {
            throw DefinitionError("$place: ${bytes.hex} is not a read request", error)
        }
    }

    private fun knownSources(ids: List<String>, place: String) {
        val unknown = ids - sourceIds
        check(unknown.isEmpty()) { "$place: unknown source \"${unknown.first()}\"" }
    }

    private fun unique(what: String, ids: List<String>) {
        val seen = mutableSetOf<String>()
        ids.forEach { id -> check(seen.add(id)) { "$what \"$id\" is defined twice" } }
    }

    private fun isCanId(text: String) = (text.length == 3 || text.length == 8) && text.isHex()

    private inline fun check(condition: Boolean, message: () -> String) {
        if (!condition) fail(message())
    }

    private fun fail(message: String): Nothing = throw DefinitionError(message)

    private companion object {
        const val SCHEMA = 1

        /** The vans the apps offer to choose from. */
        val VARIANTS = listOf("ze33", "ze22")
    }
}
