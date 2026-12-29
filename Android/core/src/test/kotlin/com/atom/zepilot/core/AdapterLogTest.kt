package com.atom.zepilot.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterLogTest {
    private val log = AdapterLog(setOf(hex("2181")))

    private fun sent(text: String) = log.add(AdapterLogEntry.Direction.SENT, text)
    private fun received(text: String) = log.add(AdapterLogEntry.Direction.RECEIVED, text)
    private fun redacted() = log.redacted().map { it.text }

    @Test
    fun keepsTheLastLines() {
        repeat(700) { sent("$it") }
        assertEquals(500, log.entries.size)
        assertEquals("200", log.entries.first().text)
    }

    @Test
    fun masksTheAnswerThatHoldsTheNumber() {
        sent("022181")
        received("7EC1013618156463144")
        received("7EC 21 45 4D 4F 30 30 30 30")
        sent("03222002")
        received("7EC056220020D7D0000")
        assertEquals(
            listOf("022181", "7EC10**************", "7EC 21 ** ** ** ** ** ** **", "03222002", "7EC056220020D7D0000"),
            redacted(),
        )
    }

    @Test
    fun masksItWithoutHeadersToo() {
        sent("2181")
        received("013")
        received("0: 61 81 56 46 31 44")
        assertEquals(listOf("2181", "013", "0: ** ** ** ** ** **"), redacted())
    }

    @Test
    fun masksItWhateverTheRequest() {
        sent("0322F190")
        received("7EC101462F190564631")
        received("7EC2144454D4F303030")
        received("7EC2230303030303030")
        assertTrue(redacted().drop(1).all { it.substring(5).all { char -> char == '*' } })
    }

    @Test
    fun masksItAsTextButNotAFrameOfTheSameLength() {
        sent("ATI")
        received("ELM327 v1.5")
        sent("03222002")
        received("VF1DEMO0000000000")
        received("7EC05622002AABBCC")
        assertEquals(listOf("03222002", "*****************", "7EC05622002AABBCC"), redacted().drop(2))
    }

    /** The request already left the log, but not all of its answer. */
    @Test
    fun masksTheEndOfAnOldAnswer() {
        received("7EC2144454D4F303030")
        sent("ATI")
        assertEquals(listOf("7EC21**************", "ATI"), redacted())
    }

    /** The answer came after the timeout: the interruption and the reset did not ask for it. */
    @Test
    fun masksALateAnswer() {
        for (line in listOf("022181", " ", "ATZ")) sent(line)
        received("7EC1013618156463144")
        received("ELM327 v1.5")
        sent("03222002")
        received("7EC056220020D7D0000")
        assertEquals(
            listOf("022181", " ", "ATZ", "7EC10**************", "ELM327 v1.5", "03222002", "7EC056220020D7D0000"),
            redacted(),
        )
    }

    @Test
    fun leavesTheOtherLongAnswersReadable() = runTest {
        val adapter = SimulatedAdapter(Protocol.definition, Protocol.ze33, clock = clock)
        val session = readySession(adapter, backgroundScope)
        session.request(Protocol.ecu("lbc"), hex("2141"))
        val cells = session.log.entries.size
        session.request(Protocol.ecu("evc"), hex("2181"))
        val redacted = session.log.redacted()
        assertEquals(session.log.entries.take(cells), redacted.take(cells))
        val number = Bytes.of(SimulatedValues.DEMO_VIN.toByteArray()).hex
        assertFalse(redacted.any { number.take(8) in it.text || number.takeLast(8) in it.text })
    }
}
