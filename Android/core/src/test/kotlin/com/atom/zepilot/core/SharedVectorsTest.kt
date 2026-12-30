package com.atom.zepilot.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/** Every vector of `Protocol/test-vectors`, which the iOS engine passes too. */
class SharedVectorsTest {
    private val definition = Protocol.definition

    @Test
    fun everyVectorFileHasATest() {
        val tested = setOf(
            "ble-profiles", "console", "derived", "elm-replies", "faults", "isotp",
            "layouts", "policy", "replies", "signals", "simulator", "twins",
        )
        assertEquals(tested.map { "$it.json" }.toSet(), Protocol.vectorFiles())
    }

    @Test
    fun isotp() {
        for (case in Protocol.vectors("isotp")) {
            val name = case.text("name")
            val frames = case.list("frames").map(::frame)
            val id = case.text("id")!!.toInt(16)
            val error = case.text("error")
            if (error == null) {
                assertEquals(name, case.list("messages").map { it.string }, IsoTpAssembler.assemble(frames, id).map { it.hex })
                continue
            }
            val thrown = assertThrows(name, IsoTpError::class.java) { IsoTpAssembler.assemble(frames, id) }
            val expected = when (error) {
                "unexpectedSequence" -> IsoTpError.UnexpectedSequence::class
                "incomplete" -> IsoTpError.Incomplete::class
                "malformed" -> IsoTpError.Malformed::class
                else -> error("Unknown error $error")
            }
            assertEquals(name, expected, thrown::class)
        }
    }

    @Test
    fun elmReplies() {
        for (case in Protocol.vectors("elm-replies")) {
            val name = case.text("name")
            val reply = ElmReplyParser.parse(case.text("text")!!, case.text("command"))
            when {
                "frames" in case -> assertEquals(name, ElmReply.Frames(case.list("frames").map(::frame)), reply)
                "payload" in case ->
                    assertEquals(name, ElmReply.Payload(listOf(hex(case.text("payload")!!)), isComplete = true), reply)
                "lines" in case -> assertEquals(name, ElmReply.Text(case.list("lines").map { it.string }), reply)
                else -> assertEquals(name, failure(case.text("failure")!!), (reply as ElmReply.Failure).failure)
            }
        }
    }

    @Test
    fun replies() {
        for (case in Protocol.vectors("replies")) {
            val name = case.text("name")
            val reply = DiagnosticReply.interpret(listOf(hex(case.text("message")!!)), hex(case.text("request")!!))
            when {
                "positive" in case -> assertEquals(name, DiagnosticReply.Positive(hex(case.text("positive")!!)), reply)
                "negative" in case -> {
                    val code = (reply as DiagnosticReply.Negative).code
                    assertEquals(name, case.text("negative")!!.toInt(16), code.value)
                    assertEquals(name, case.text("negativeName"), code.name)
                }
                case.flag("mismatch") == true -> assertEquals(name, DiagnosticReply.Mismatch, reply)
                case.flag("pending") == true -> assertEquals(name, DiagnosticReply.Pending, reply)
                else -> fail("$name expects nothing")
            }
        }
    }

    @Test
    fun signals() {
        for (case in Protocol.vectors("signals")) {
            val name = case.text("name")!!
            val data = hex(case.text("data")!!)
            val layout = case.text("layout")
            val sources: List<SignalSource> = case.text("frame")?.let { frame -> definition.broadcasts.filter { it.frame == frame } }
                ?: definition.requests.filter { it.send.hex == case.text("request") && (it.layout == null || it.layout == layout) }
            assertTrue("$name: nothing to decode with", sources.isNotEmpty())
            val decoded = sources.flatMap { SignalDecoder.decode(it, data) }.associateBy { it.signalId }

            for ((id, value) in case.entries("values")) {
                assertEquals("$name, $id", value.number, checkNotNull(decoded[id]?.value) { "$name: $id is missing" }, 0.0001)
            }
            for ((id, text) in case.entries("texts")) assertEquals("$name, $id", text.string, decoded[id]?.text)
            for (id in case.list("invalid").map { it.string }) {
                assertEquals("$name, $id", false, checkNotNull(decoded[id]) { "$name: $id is missing" }.isValid)
            }
            if (case.entries("values").isEmpty() && "texts" !in case && "invalid" !in case) {
                assertTrue(name, decoded.isEmpty())
            }
        }
    }

    @Test
    fun faults() {
        val parser = FaultParser(definition.faultCatalog)
        for (case in Protocol.vectors("faults")) {
            val name = case.text("name")
            val format = if (case.text("format") == "uds") FaultFormat.UDS else FaultFormat.KWP
            val faults = parser.parse(hex(case.text("data")!!), format, case.text("ecu")!!, case.text("layout"))
            if (case.flag("unreadable") == true) {
                assertNull(name, faults)
                continue
            }
            val expected = case.list("faults").map { it.jsonObject }
            assertEquals(name, expected.size, faults!!.size)
            for ((wanted, fault) in expected.zip(faults)) {
                assertEquals(name, wanted.text("code"), fault.codeText)
                assertEquals(name, wanted.flag("active"), fault.isActive)
                assertEquals(name, wanted.flag("stored"), fault.isStored)
                assertEquals(name, wanted.text("title"), fault.title?.en)
                assertEquals(name, wanted.text("failure"), fault.failure?.en)
                assertEquals(name, wanted.flag("highVoltage"), fault.isHighVoltage)
            }
        }
    }

    @Test
    fun layouts() = runTest {
        for (case in Protocol.vectors("layouts")) {
            val answers = case.entries("answers").map { (send, data) -> hex(send) to hex(data.string) }.toMap()
            val asked = mutableListOf<Bytes>()
            val detection = LayoutDetector.detect(Protocol.ecu(case.text("ecu")!!)) { probe ->
                asked += probe
                answers[probe]?.let { DiagnosticReply.Positive(it) } ?: DiagnosticReply.Negative(NegativeCode(0x31))
            }
            val name = case.text("name")
            val expected = case.text("layout")
            if (expected == null) {
                assertEquals(name, LayoutDetection.Unknown, detection)
            } else {
                assertEquals(name, expected, (detection as LayoutDetection.Detected).layout.id)
            }
            assertEquals("$name: a probe was repeated", asked.distinct(), asked)
        }
    }

    @Test
    fun policy() {
        for (case in Protocol.vectors("policy")) {
            val clear = case.text("clear")
            val (bytes, isAllowed) = if (clear == null) {
                hex(case.text("bytes")!!) to case.flag("read")!!
            } else {
                hex(clear) to case.flag("allowed")!!
            }
            val check = {
                if (clear == null) definition.policy.validateRead(bytes)
                else definition.policy.validateClear(bytes, case.text("ecu")!!)
            }
            if (isAllowed) check() else assertThrows(case.toString(), NotReadOnly::class.java) { check() }
        }
    }

    @Test
    fun console() {
        val guard = ConsoleGuard(definition.policy)
        for (case in Protocol.vectors("console")) {
            val text = case.text("text")!!
            val input = guard.check(text)
            when {
                "adapter" in case -> assertEquals(text, ConsoleInput.AdapterCommand(case.text("adapter")!!), input)
                "vehicle" in case -> assertEquals(text, ConsoleInput.VehicleRequest(hex(case.text("vehicle")!!)), input)
                else -> {
                    val name = when ((input as ConsoleInput.Refused).reason) {
                        ConsoleRefusal.Empty -> "empty"
                        ConsoleRefusal.NotHex -> "notHex"
                        ConsoleRefusal.TooLong -> "tooLong"
                        is ConsoleRefusal.WritesToTheVan -> "writesToTheVan"
                        is ConsoleRefusal.ChangesTheAdapter -> "changesTheAdapter"
                    }
                    assertEquals(text, case.text("refusal"), name)
                }
            }
        }
    }

    /** That it writes says more than its length, and nothing slips through by being long. */
    @Test
    fun aLongWriteIsRefusedAsAWrite() {
        val guard = ConsoleGuard(definition.policy)
        fun reason(text: String) = (guard.check(text) as ConsoleInput.Refused).reason
        assertEquals(ConsoleRefusal.WritesToTheVan(0x2E), reason("2E 20 02 00 00 00 00 00 00 00"))
        assertEquals(ConsoleRefusal.WritesToTheVan(0x14), reason("14FFFFFF"))
        assertEquals(ConsoleRefusal.TooLong, reason("22 20 02 20 03 20 04 20 05"))
    }

    @Test
    fun layoutsWaitForAClearAnswer() = runTest {
        for (code in listOf(0x21, 0x22)) {
            val detection = LayoutDetector.detect(Protocol.ecu("bcb")) { DiagnosticReply.Negative(NegativeCode(code)) }
            assertEquals(LayoutDetection.Inconclusive, detection)
        }
        assertEquals(LayoutDetection.Inconclusive, LayoutDetector.detect(Protocol.ecu("bcb")) { DiagnosticReply.Mismatch })
        assertEquals(LayoutDetection.NoAnswer, LayoutDetector.detect(Protocol.ecu("bcb")) { null })
    }

    @Test
    fun derived() {
        val now = Instant.parse("2026-01-01T12:00:00Z")
        for (case in Protocol.vectors("derived")) {
            val readings = case.entries("inputs").mapValues { (id, value) ->
                Reading(id, value = value.number, date = now, freshFor = 5.seconds)
            }
            val derived = DerivedValues.calculate(readings, Protocol.ze33, now).associate { it.signalId to it.value!! }
            val expected = case.entries("values")
            assertEquals(case.text("name"), expected.keys, derived.keys)
            for ((id, value) in expected) assertEquals(case.text("name"), value.number, derived.getValue(id), 0.0001)
        }
    }

    @Test
    fun twins() {
        for (case in Protocol.vectors("twins")) {
            val values = case.entries("values").mapValues { it.value.number }
            val found = definition.distinctValues(case.list("ids").map { it.string }) { values[it] }
            assertEquals(case.text("name"), case.list("shown").map { it.string }, found.ids)
            assertEquals(case.text("name"), case.list("differing").map { it.string }.toSet(), found.differing)
        }
    }

    @Test
    fun bleProfiles() {
        val matcher = BleProfileMatcher(Protocol.catalog)
        val properties = mapOf(
            "read" to GattProperty.READ,
            "notify" to GattProperty.NOTIFY,
            "indicate" to GattProperty.INDICATE,
            "write" to GattProperty.WRITE,
            "writeWithoutResponse" to GattProperty.WRITE_WITHOUT_RESPONSE,
        )
        for (case in Protocol.vectors("ble-profiles")) {
            val services = case.list("services").map { it.jsonObject }.map { service ->
                DiscoveredService(
                    service.text("uuid")!!,
                    service.list("characteristics").map { it.jsonObject }.map { characteristic ->
                        val names = characteristic.list("properties").map { it.string }
                        DiscoveredCharacteristic(characteristic.text("uuid")!!, names.map(properties::getValue).toSet())
                    },
                )
            }
            val expected = case.list("candidates").map { it.jsonObject }.map {
                val writeType = when (it.text("writeType")) {
                    "withResponse" -> GattWriteType.WITH_RESPONSE
                    else -> GattWriteType.WITHOUT_RESPONSE
                }
                GattCandidate(it.text("service")!!, it.text("notify")!!, it.text("write")!!, writeType)
            }
            assertEquals(case.text("name"), expected, matcher.candidates(services))
        }
    }

    /** The values go through the whole simulated van: encoded into its answers, then decoded. */
    @Test
    fun simulator() {
        for (case in Protocol.vectors("simulator")) {
            val variant = definition.variant(case.text("variant")!!)!!
            val scenario = SimulatedScenario.valueOf(case.text("scenario")!!.uppercase())
            val time = case.getValue("time").number
            val values = SimulatedValues.at(time, scenario, variant)
            val readings = simulatedReadings(variant, values)
            for ((id, expectation) in case.entries("values")) {
                val (expected, tolerance) = expectation.jsonArray.map { it.number }
                val name = "${variant.id} ${scenario.name} at $time, $id"
                assertEquals(name, expected, checkNotNull(readings[id]) { "$name is missing" }, tolerance)
            }
        }
    }

    private fun simulatedReadings(variant: VehicleVariant, values: SimulatedValues): Map<String, Double> {
        val van = SimulatedVan(definition, variant)
        val fromRequests = definition.requests.filter { Protocol.isFitted(it, variant) }.flatMap { request ->
            val ecu = van.ecu(Protocol.ecu(request.ecu).tx) ?: return@flatMap emptyList()
            val answer = checkNotNull(van.answer(ecu, request.send, values))
            val reply = DiagnosticReply.interpret(listOf(answer), request.send) as DiagnosticReply.Positive
            SignalDecoder.decode(request, reply.data)
        }
        val fromFrames = definition.broadcasts.flatMap { broadcast ->
            val frame = van.broadcasts(values).first { it.id == broadcast.canId }
            SignalDecoder.decode(broadcast, frame.data)
        }
        return (fromRequests + fromFrames).mapNotNull { value -> value.value?.let { value.signalId to it } }.toMap()
    }

    private fun frame(element: JsonElement): CanFrame {
        val (id, data) = element.jsonArray.map { it.string }
        return CanFrame(id.toInt(16), hex(data))
    }

    private fun failure(name: String): ElmFailure = when (name) {
        "noData" -> ElmFailure.NO_DATA
        "unableToConnect" -> ElmFailure.UNABLE_TO_CONNECT
        "canError" -> ElmFailure.CAN_ERROR
        "unknownCommand" -> ElmFailure.UNKNOWN_COMMAND
        "stopped" -> ElmFailure.STOPPED
        "bufferFull" -> ElmFailure.BUFFER_FULL
        "rxError" -> ElmFailure.RX_ERROR
        "internalError" -> ElmFailure.INTERNAL_ERROR
        "lowVoltageReset" -> ElmFailure.LOW_VOLTAGE_RESET
        "flowControlTimeout" -> ElmFailure.FLOW_CONTROL_TIMEOUT
        else -> error("Unknown failure $name")
    }
}
