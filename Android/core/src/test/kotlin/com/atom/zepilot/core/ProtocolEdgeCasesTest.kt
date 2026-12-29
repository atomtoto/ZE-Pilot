package com.atom.zepilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the shared vectors do not cover: other adapters' habits and damaged messages. */
class ProtocolEdgeCasesTest {
    private fun failure(text: String, command: String? = null) = (ElmReplyParser.parse(text, command) as? ElmReply.Failure)?.failure

    @Test
    fun knowsEveryFailure() {
        val messages = mapOf(
            "BUS INIT: ...ERROR" to ElmFailure.BUS_INIT_ERROR,
            "BUS BUSY" to ElmFailure.BUS_BUSY,
            "BUS ERROR" to ElmFailure.BUS_ERROR,
            "FB ERROR" to ElmFailure.FEEDBACK_ERROR,
            "DATA ERROR" to ElmFailure.DATA_ERROR,
            "7EC0562<DATA ERROR" to ElmFailure.DATA_ERROR,
            "act alert" to ElmFailure.ACTIVITY_ALERT,
            "!LP ALERT" to ElmFailure.LOW_POWER_ALERT,
            "OUT OF MEMORY" to ElmFailure.OUT_OF_MEMORY,
            "UART RX OVERFLOW" to ElmFailure.UART_OVERFLOW,
            "NODATA" to ElmFailure.NO_DATA,
        )
        for ((text, expected) in messages) assertEquals(text, expected, failure("$text\r\r"))
        assertEquals(ElmFailure.UNKNOWN_COMMAND, failure("ATAL\r?\r\r", "ATAL"))
    }

    @Test
    fun aStrayLineDoesNotHideTheFrames() {
        val reply = ElmReplyParser.parse("BUS INIT: OK\r7EC056220020D7D0000\rgarbage\r7EC\r", "03222002")
        assertEquals(ElmReply.Frames(listOf(CanFrame(0x7EC, hex("056220020D7D0000")))), reply)
    }

    @Test
    fun readsAnswersWithoutIds() {
        assertEquals(ElmReply.Payload(listOf(hex("6220020D7D")), true), ElmReplyParser.parse("6220020D7D\r", "222002"))
        val cut = ElmReplyParser.parse("009\r0:616100105F90\r2:C8C8C8\r", "2161")
        assertEquals("a missing line", ElmReply.Payload(listOf(hex("616100105F90")), false), cut)
        val waiting = ElmReplyParser.parse("7F2178\r61040A\r", "2104") as ElmReply.Payload
        assertEquals(DiagnosticReply.Positive(hex("0A")), DiagnosticReply.interpret(waiting.messages, hex("2104")))
    }

    @Test
    fun framesBeforeAFailureAreKeptApart() {
        val reply = ElmReplyParser.parse("7BB1010000102030405\rBUFFER FULL\r\r") as ElmReply.Failure
        assertEquals(listOf(CanFrame(0x7BB, hex("1010000102030405"))), reply.frames)
    }

    @Test
    fun refusesDamagedMessages() {
        fun assemble(vararg frames: String) = IsoTpAssembler.assemble(frames.map { CanFrame(0x7BB, hex(it)) }, 0x7BB)
        for (frame in listOf("00", "0562", "1005010203040506", "1000010203040506", "10100102")) {
            assertThrows(frame, IsoTpError.Malformed::class.java) { assemble(frame) }
        }
        val interrupted = assertThrows(IsoTpError.Incomplete::class.java) { assemble("1010000102030405", "0361040A") }
        assertEquals(16 to 6, interrupted.expected to interrupted.received)
        assertTrue(assemble().isEmpty())
        // The "go on" of another tester carries no data, wherever it comes.
        assertEquals(listOf(hex("61040A")), assemble("3000000000000000", "0361040A"))
        assertEquals(1, assemble("1008010203040506", "3000000000000000", "210708").size)
    }

    @Test
    fun readsTheLongestMessage() {
        val frames = listOf(CanFrame(1, hex("1FFF000000000000"))) + (1..585).map { CanFrame(1, Bytes.of(0x20 or (it and 0xF), 1, 1, 1, 1, 1, 1, 1)) }
        assertEquals(4095, IsoTpAssembler.assemble(frames, 1).single().size)
    }

    @Test
    fun skipsTheRequestForTime() {
        val messages = listOf(hex("7F2278"), hex("7F2278"), hex("6220020D7D"))
        assertEquals(DiagnosticReply.Positive(hex("0D7D")), DiagnosticReply.interpret(messages, hex("222002")))
        assertEquals(DiagnosticReply.Mismatch, DiagnosticReply.interpret(emptyList(), hex("222002")))
    }

    @Test
    fun namesOnlyTheKnownRefusals() {
        assertEquals("conditionsNotCorrect", NegativeCode(0x22).name)
        assertEquals(null, NegativeCode(0x99).name)
        assertEquals("99", NegativeCode(0x99).toString())
    }
}
