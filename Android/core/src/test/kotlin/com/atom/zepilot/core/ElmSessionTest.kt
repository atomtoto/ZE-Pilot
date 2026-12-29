package com.atom.zepilot.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ElmSessionTest {
    private val evc = Protocol.ecu("evc")
    private val lbc = Protocol.ecu("lbc")
    private val soc = hex("222002")

    private fun positive(data: String) = DiagnosticReply.Positive(hex(data))

    private suspend inline fun <reified T : Throwable> assertFails(action: suspend () -> Unit): T {
        try {
            action()
        } catch (error: Throwable) {
            if (error is T) return error
            throw error
        }
        fail("Nothing was thrown")
        error("unreachable")
    }

    // Initialisation

    @Test
    fun initializesInOrder() = runTest {
        val adapter = ScriptedAdapter.with()
        val session = readySession(adapter, backgroundScope)
        assertEquals(
            listOf(
                "ATZ", "ATE0", "ATL0", "ATS0", "ATH1", "ATAL", "ATCAF0", "ATAT1", "ATST32", "ATSP6",
                "ATI", "AT@1", "STI", "STDI", "ATRV",
            ),
            adapter.commands,
        )
        val expected = AdapterInfo(
            elmVersion = "ELM327 v1.5",
            deviceDescription = "OBDII to RS232 Interpreter",
            voltage = 12.6,
            refusedCommands = listOf("STI", "STDI"),
        )
        assertEquals(expected, session.info)
    }

    @Test
    fun usesTheWarmResetWhenTheFullOneIsNotKnown() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATZ") "?" else ScriptedAdapter.setting(it) }
        readySession(adapter, backgroundScope)
        assertEquals(listOf("ATZ", "ATWS", "ATE0"), adapter.commands.take(3))
    }

    @Test
    fun usesTheWarmResetWhenTheFullOneIsSilent() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATZ") null else if (it == "ATWS") "ELM327 v2.1" else ScriptedAdapter.setting(it) }
        readySession(adapter, backgroundScope)
        assertEquals(listOf("ATZ", "ATWS", "ATE0"), adapter.commands.take(3))
    }

    @Test
    fun reportsASilentAdapter() = runTest {
        val adapter = ScriptedAdapter { null }.apply { onInterrupt = null }
        assertFails<ElmError.AdapterSilent> { readySession(adapter, backgroundScope) }
    }

    @Test
    fun reportsARequiredCommandThatIsRefused() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATH1") "?" else ScriptedAdapter.setting(it) }
        val error = assertFails<ElmError.AdapterUnsupported> { readySession(adapter, backgroundScope) }
        assertEquals("ATH1", error.command)
    }

    @Test
    fun anAdapterThatAddsTheLengthGetsTheBareRequest() = runTest {
        val adapter = ScriptedAdapter {
            when (it) {
                "ATCAF0" -> "?"
                "222002" -> "7EC056220020D7D0000"
                else -> ScriptedAdapter.setting(it)
            }
        }
        val session = readySession(adapter, backgroundScope)
        assertTrue(session.info.addsLengthByte)
        assertEquals(positive("0D7D"), session.request(evc, soc))
    }

    /** With a wrong guess, the van would receive other bytes than those that were checked. */
    @Test
    fun believesOnlyAClearYes() = runTest {
        for (setting in listOf("ATCAF0", "ATSH7E4", "ATCRA7EC")) {
            for (unclear in listOf("", "STOPPED", "CAN ERROR", "7EC056220020D7DAAAA")) {
                var isClear = false
                val adapter = ScriptedAdapter {
                    when {
                        it == setting && !isClear -> unclear.also { isClear = true }
                        it == "03222002" -> "7EC056220020D7DAAAA"
                        else -> ScriptedAdapter.setting(it)
                    }
                }
                val session = ElmSession(adapter, Protocol.definition, backgroundScope)
                session.open()
                // The adapter is known to take the framing or not only once it is set up.
                if (setting == "ATCAF0") {
                    assertEquals(setting, assertFails<ElmError.AdapterUnsupported> { session.request(evc, soc) }.command)
                } else {
                    assertFails<ElmError.AdapterRestarted> { session.request(evc, soc) }
                }
                assertEquals("$setting answered $unclear", emptyList<String>(), adapter.vehicleCommands)
                assertEquals(positive("0D7D"), session.request(evc, soc))
                assertEquals(2, adapter.commands.count { it == "ATZ" })
            }
        }
    }

    @Test
    fun reportsAnAdapterThatRefusesEveryReset() = runTest {
        val adapter = ScriptedAdapter { if (it in ElmLink.RESETS) "?" else ScriptedAdapter.setting(it) }
        assertEquals("ATZ", assertFails<ElmError.AdapterUnsupported> { readySession(adapter, backgroundScope) }.command)
    }

    /**
     * The length byte 04 is also the service that clears the faults of every computer, which an
     * adapter back to its first settings would send.
     */
    @Test
    fun setsTheFramingAgainBeforeALengthThatIsAlsoAService() = runTest {
        val adapter = ScriptedAdapter { ScriptedAdapter.setting(it) ?: "7EC056220020D7D0000" }
        val session = readySession(adapter, backgroundScope)
        session.request(evc, soc)
        adapter.commands.clear()
        session.request(evc, hex("22200220"))
        assertEquals(listOf("ATCAF0", "ATSH7E4", "ATCRA7EC", "ATFCSH7E4", "0422200220"), adapter.commands)
    }

    // Selection

    @Test
    fun selectsAComputerOnlyWhenItChanges() = runTest {
        val adapter = ScriptedAdapter.with(
            "03222002" to "7EC056220020D7D0000",
            "03222003" to "7EC0562200300000000",
            "022104" to "7BB037F2112",
        )
        val session = readySession(adapter, backgroundScope)
        adapter.commands.clear()
        session.request(evc, soc)
        session.request(evc, hex("222003"))
        session.request(lbc, hex("2104"))
        assertEquals(
            listOf(
                "ATSH7E4", "ATCRA7EC", "ATFCSH7E4", "ATFCSD300000", "ATFCSM1", "03222002", "03222003",
                "ATSH79B", "ATCRA7BB", "ATFCSH79B", "022104",
            ),
            adapter.commands,
        )
    }

    @Test
    fun stopsSettingUpFlowControlOnceRefused() = runTest {
        val adapter = ScriptedAdapter {
            if (it.startsWith("ATFC")) "?" else ScriptedAdapter.setting(it) ?: "NO DATA"
        }
        val session = readySession(adapter, backgroundScope)
        assertFails<ElmError.Failed> { session.request(evc, soc) }
        assertFails<ElmError.Failed> { session.request(lbc, hex("2104")) }
        assertEquals(1, adapter.commands.count { it.startsWith("ATFC") })
        assertFalse(session.info.supportsFlowControlSetup)
    }

    // Requests

    @Test
    fun nothingButAReadLeavesTheSession() = runTest {
        val adapter = ScriptedAdapter.with()
        val session = readySession(adapter, backgroundScope)
        adapter.commands.clear()
        for (bytes in listOf("1003", "14FFFFFF", "2701", "2E200200", "3101FF00", "3E00", "04")) {
            assertFails<NotReadOnly> { session.request(evc, hex(bytes)) }
        }
        for (command in listOf("ATZ", "14FFFFFF", "0414FFFFFF", "ATSH7E4")) {
            assertFails<IllegalArgumentException> { session.send(command) }
        }
        assertEquals(emptyList<String>(), adapter.commands)
    }

    @Test
    fun retriesOnceWhenThereIsNoAnswer() = runTest {
        val adapter = ScriptedAdapter.with()
        val session = readySession(adapter, backgroundScope)
        val error = assertFails<ElmError.Failed> { session.request(evc, soc) }
        assertEquals(ElmFailure.NO_DATA, error.failure)
        assertEquals(listOf("03222002", "03222002"), adapter.vehicleCommands)
    }

    @Test
    fun retriesADamagedAnswerOnce() = runTest {
        for (damaged in listOf("7EC0562", "7EC2056200200000000", "DATA ERROR", "BUFFER FULL", "CAN ERROR")) {
            var asked = 0
            val adapter = ScriptedAdapter {
                if (it != "03222002") return@ScriptedAdapter ScriptedAdapter.setting(it)
                if (++asked == 1) damaged else "7EC056220020D7DAAAA"
            }
            val session = readySession(adapter, backgroundScope)
            assertEquals(damaged, positive("0D7D"), session.request(evc, soc))
            assertEquals(damaged, listOf("03222002", "03222002"), adapter.vehicleCommands)
        }
    }

    @Test
    fun asksNothingOfASleepingVan() = runTest {
        val adapter = ScriptedAdapter.with()
        val session = readySession(adapter, backgroundScope)
        session.isVanAsleep = true
        assertFails<ElmError.VehicleAsleep> { session.request(evc, soc) }
        assertFails<ElmError.VehicleAsleep> { session.layout(lbc) }
        assertFails<ElmError.VehicleAsleep> { session.clearFaults(evc, null, hex("14FFFFFF")) }
        assertEquals(12.6, session.readVoltage()!!, 0.0)
        assertEquals(emptyList<String>(), adapter.vehicleCommands)
        session.isVanAsleep = false
        assertFails<ElmError.Failed> { session.request(evc, soc) }
    }

    @Test
    fun neverRepeatsARefusedRequest() = runTest {
        val adapter = ScriptedAdapter.with("03222002" to "7EC037F2231")
        val session = readySession(adapter, backgroundScope)
        assertEquals(DiagnosticReply.Negative(NegativeCode(0x31)), session.request(evc, soc))
        assertEquals(listOf("03222002"), adapter.vehicleCommands)
    }

    @Test
    fun ignoresTheFramesOfOtherComputers() = runTest {
        val adapter = ScriptedAdapter.with("03222002" to "7E80341050A\r7EC056220020D7D0000")
        val session = readySession(adapter, backgroundScope)
        assertEquals(positive("0D7D"), session.request(evc, soc))
    }

    @Test
    fun waitsLongerForAComputerThatAsksForTime() = runTest {
        var asked = 0
        val adapter = ScriptedAdapter {
            if (it != "03222002") return@ScriptedAdapter ScriptedAdapter.setting(it) ?: "NO DATA"
            if (++asked == 1) "7EC037F2278" else "7EC056220020D7D0000"
        }
        val session = readySession(adapter, backgroundScope)
        val start = currentTime
        assertEquals(positive("0D7D"), session.request(evc, soc))
        assertEquals(500, currentTime - start)
        session.request(evc, soc)
        assertEquals(
            listOf("03222002", "ATSTFF", "03222002", "ATST32", "03222002"),
            adapter.commands.dropWhile { it != "03222002" },
        )
    }

    // Quick replies

    @Test
    fun asksForASingleAnswerOnceItIsKnownToFitInOneFrame() = runTest {
        val adapter = ScriptedAdapter.with("03222002" to "7EC056220020D7D0000", "032220021" to "7EC056220020D7E0000")
        val session = readySession(adapter, backgroundScope)
        assertEquals(positive("0D7D"), session.request(evc, soc))
        assertEquals(positive("0D7E"), session.request(evc, soc))
        assertEquals(listOf("03222002", "032220021"), adapter.vehicleCommands)
    }

    @Test
    fun neverShortensALongAnswer() = runTest {
        val adapter = ScriptedAdapter.with("022104" to "7BB1009610400000000\r7BB21000000AAAAAAAA")
        val session = readySession(adapter, backgroundScope)
        repeat(2) { session.request(lbc, hex("2104")) }
        assertEquals(listOf("022104", "022104"), adapter.vehicleCommands)
    }

    @Test
    fun dropsTheShortcutWhenItGivesNothing() = runTest {
        for (failure in listOf("NO DATA", "", "7EC037F2278", "7EC100A622002010203")) {
            val adapter = ScriptedAdapter.with("03222002" to "7EC056220020D7D0000", "032220021" to failure)
            val session = readySession(adapter, backgroundScope)
            repeat(3) { assertEquals(failure, positive("0D7D"), session.request(evc, soc)) }
            assertEquals(failure, listOf("03222002", "032220021", "03222002", "03222002"), adapter.vehicleCommands)
        }
    }

    @Test
    fun dropsEveryShortcutWhenTheAdapterDoesNotKnowThem() = runTest {
        val adapter = ScriptedAdapter {
            when (it) {
                "03222002" -> "7EC056220020D7D0000"
                "03222003" -> "7EC0562200300000000"
                else -> ScriptedAdapter.setting(it) ?: "?"
            }
        }
        val session = readySession(adapter, backgroundScope)
        repeat(3) {
            session.request(evc, soc)
            session.request(evc, hex("222003"))
        }
        assertEquals(1, adapter.vehicleCommands.count { it.length % 2 == 1 })
    }

    /** An error on the network says nothing about the digit. */
    @Test
    fun keepsTheShortcutAfterANetworkError() = runTest {
        var shortcuts = 0
        val adapter = ScriptedAdapter {
            when (it) {
                "032220021" -> if (++shortcuts == 1) "CAN ERROR" else "7EC056220020D7DAAAA"
                "03222002" -> "7EC056220020D7DAAAA"
                else -> ScriptedAdapter.setting(it)
            }
        }
        val session = readySession(adapter, backgroundScope)
        repeat(3) { assertEquals(positive("0D7D"), session.request(evc, soc)) }
        assertEquals(listOf("03222002", "032220021", "03222002", "032220021"), adapter.vehicleCommands)
    }

    /** The van did not get the request with the digit: the plain one still has its second try. */
    @Test
    fun retriesAfterARefusedShortcut() = runTest {
        var asked = 0
        val adapter = ScriptedAdapter {
            when (it) {
                "032220021" -> "?"
                "03222002" -> if (++asked == 2) "NO DATA" else "7EC056220020D7DAAAA"
                else -> ScriptedAdapter.setting(it)
            }
        }
        val session = readySession(adapter, backgroundScope)
        repeat(2) { assertEquals(positive("0D7D"), session.request(evc, soc)) }
        assertEquals(listOf("03222002", "032220021", "03222002", "03222002"), adapter.vehicleCommands)
    }

    // Time and order

    @Test
    fun aLateReplyIsNeverGivenToTheNextCommand() = runTest {
        var isSlow = true
        val adapter = ScriptedAdapter {
            when (it) {
                "03222002" -> if (isSlow) null else "7EC05622002AAAA0000"
                "03222003" -> "7EC05622003BBBB0000"
                else -> ScriptedAdapter.setting(it)
            }
        }
        // The answer comes together with the prompt, just after the space that stops the adapter.
        adapter.onInterrupt = "7EC056220020D7D0000\r\r>"
        val session = readySession(adapter, backgroundScope)
        assertFails<ElmError.Timeout> { session.request(evc, soc) }
        isSlow = false
        assertEquals(1, adapter.interruptions)
        assertEquals(positive("BBBB"), session.request(evc, hex("222003")))
        assertFalse("A prompt that came back needs no reset", adapter.commands.drop(1).contains("ATZ"))
    }

    @Test
    fun aLostPromptResetsTheAdapterBeforeTheNextCommand() = runTest {
        var isSlow = true
        val adapter = ScriptedAdapter {
            when (it) {
                "03222002" -> if (isSlow) null else "7EC056220020D7D0000"
                else -> ScriptedAdapter.setting(it)
            }
        }
        adapter.onInterrupt = null
        val session = readySession(adapter, backgroundScope)
        assertFails<ElmError.Timeout> { session.request(evc, soc) }
        isSlow = false
        adapter.commands.clear()

        val answer = backgroundScope.async { session.request(evc, soc) }
        // The reply to the first request arrives when nobody expects it any more, even after ATZ.
        advanceTimeBy(100)
        adapter.push("7EC05622002DEAD0000\r\r>")
        assertEquals(positive("0D7D"), answer.await())
        assertEquals("ATZ", adapter.commands.first())
        assertEquals(1, adapter.commands.count { it == "ATSP6" })
    }

    @Test
    fun aLateReplyDoesNotPassForTheGreetingOfTheReset() = runTest {
        lateinit var adapter: ScriptedAdapter
        var resets = 0
        adapter = ScriptedAdapter {
            when (it) {
                "03222002" -> if (resets < 2) null else "7EC056220020D7D0000"
                "ATZ" -> {
                    if (++resets == 2) adapter.push("7EC05622002DEAD0000\r\r>")
                    "ELM327 v1.5"
                }
                else -> ScriptedAdapter.setting(it)
            }
        }
        adapter.onInterrupt = null
        val session = readySession(adapter, backgroundScope)
        assertFails<ElmError.Timeout> { session.request(evc, soc) }
        assertEquals(positive("0D7D"), session.request(evc, soc))
        assertEquals("ELM327 v1.5", session.info.elmVersion)
    }

    @Test
    fun aCancelledCallerLeavesNoUnreadReply() = runTest {
        var isSlow = true
        val adapter = ScriptedAdapter {
            when (it) {
                "03222002" -> if (isSlow) null else "7EC056220020D7D0000"
                else -> ScriptedAdapter.setting(it)
            }
        }
        val session = readySession(adapter, backgroundScope)
        val request = launch { session.request(evc, soc) }
        advanceTimeBy(500)
        request.cancelAndJoin()
        isSlow = false
        assertEquals(1, adapter.interruptions)
        assertEquals(positive("0D7D"), session.request(evc, soc))
    }

    @Test
    fun aCallerCancelledDuringTheInterruptionLeavesNoUnreadReplyEither() = runTest {
        var isSlow = true
        val adapter = ScriptedAdapter {
            if (it == "03222002" && isSlow) null else ScriptedAdapter.setting(it) ?: "7EC056220020D7D0000"
        }
        adapter.onInterrupt = null
        val session = readySession(adapter, backgroundScope)
        val request = launch { session.request(evc, soc) }
        advanceTimeBy(3.2.seconds)
        assertEquals(1, adapter.interruptions)
        request.cancel()
        advanceTimeBy(300)
        adapter.push("7EC05622002DEAD0000\r\r>")
        request.join()
        isSlow = false
        assertEquals(positive("0D7D"), session.request(evc, soc))
    }

    // Restarts of the adapter

    /**
     * What an adapter needs again after a restart, before a request to the motor controller.
     * [resets] counts the ordinary set-up of the test, unless [commands] was emptied since.
     */
    private fun assertSetUpBefore(request: String, commands: List<String>, resets: Int = 2) {
        val sent = commands.lastIndexOf(request)
        val reset = commands.lastIndexOf("ATZ")
        assertTrue("$commands", reset in 0 until sent)
        assertTrue("$commands", commands.take(sent).count { it == "ATZ" } >= resets)
        assertTrue("$commands", commands.subList(reset, sent).containsAll(listOf("ATCAF0", "ATSH7E4", "ATCRA7EC", "ATFCSM1")))
    }

    @Test
    fun aRestartFailsTheCommandAndTheNextOneSetsTheAdapterUpAgain() = runTest {
        for (greeting in listOf("ELM327 v1.5", "\u0000\r\relm327 V2.3", "LV RESET", "7EC056220020D7D0000\r\rELM327 v1.5")) {
            var hasRestarted = false
            val adapter = ScriptedAdapter {
                if (it != "03222002") return@ScriptedAdapter ScriptedAdapter.setting(it)
                if (hasRestarted) "7EC056220020D7D0000" else greeting.also { hasRestarted = true }
            }
            val session = readySession(adapter, backgroundScope)
            assertFails<ElmError.AdapterRestarted> { session.request(evc, soc) }
            assertEquals("it is not sent again", listOf("03222002"), adapter.vehicleCommands)
            assertEquals(positive("0D7D"), session.request(evc, soc))
            assertSetUpBefore("03222002", adapter.commands)
        }
    }

    @Test
    fun aRestartBetweenTwoCommandsIsNoticedBeforeTheNextOne() = runTest {
        val adapter = ScriptedAdapter.with("03222002" to "7EC056220020D7D0000", "032220021" to "7EC056220020D7D0000")
        val session = readySession(adapter, backgroundScope)
        session.request(evc, soc)
        adapter.commands.clear()
        adapter.push("\r\rELM327 v1.5\r\r>")
        advanceTimeBy(1.seconds)
        assertEquals(positive("0D7D"), session.request(evc, soc))
        assertEquals("ATZ", adapter.commands.first())
        assertSetUpBefore("032220021", adapter.commands, resets = 1)
        assertEquals(listOf("032220021"), adapter.vehicleCommands)
    }

    @Test
    fun aGreetingStillArrivingIsNoticedToo() = runTest {
        val adapter = ScriptedAdapter.with("03222002" to "7EC056220020D7D0000")
        val session = readySession(adapter, backgroundScope)
        session.request(evc, soc)
        adapter.commands.clear()
        adapter.push("\r\rELM3")
        val answer = backgroundScope.async { session.request(evc, soc) }
        advanceTimeBy(100)
        assertTrue(adapter.commands.isEmpty())
        adapter.push("27 v1.5\r\r>")
        assertEquals(positive("0D7D"), answer.await())
        assertEquals("ATZ", adapter.commands.first())
    }

    @Test
    fun anAdapterMayGreetTwiceWhileItWakes() = runTest {
        lateinit var adapter: ScriptedAdapter
        var resets = 0
        adapter = ScriptedAdapter {
            if (it == "ATZ" && ++resets == 1) adapter.push("ELM327 v1.5\r\r>")
            ScriptedAdapter.setting(it)
        }
        val session = readySession(adapter, backgroundScope)
        assertEquals("ELM327 v1.5", session.info.elmVersion)
        assertEquals(2, resets)
    }

    @Test
    fun aCopyThatDescribesItselfAsItGreetsIsNotRestarting() = runTest {
        val adapter = ScriptedAdapter { if (it == "AT@1" || it == "STI") "ELM327 v1.5" else ScriptedAdapter.setting(it) }
        val session = readySession(adapter, backgroundScope)
        assertEquals("ELM327 v1.5", session.info.deviceDescription)
        assertEquals(1, adapter.commands.count { it == "ATZ" })
    }

    @Test
    fun aRestartWhileListeningIsNotASilentBus() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATMA") "ELM327 v1.5" else ScriptedAdapter.setting(it) }
        val session = readySession(adapter, backgroundScope)
        assertFails<ElmError.AdapterRestarted> { session.listen(duration = 1.seconds) }
        assertTrue(session.info.supportsMonitoring)
    }

    /** The adapter restarts between two lines of the same request: the rest must not be sent. */
    @Test
    fun stopsInTheMiddleOfARequest() = runTest {
        for (unasked in listOf("\r\rELM327 v1.5\r\r>", "LV RESET\r\r>", "7EC05622002DEAD")) {
            var hasRestarted = false
            val adapter = ScriptedAdapter {
                when {
                    it == "ATSH7E4" && !hasRestarted -> "OK\r\r>$unasked".also { hasRestarted = true }
                    it == "03222002" -> "7EC056220020D7DAAAA"
                    else -> ScriptedAdapter.setting(it)
                }
            }
            adapter.addsPrompt = { it != "ATSH7E4" || adapter.commands.count { sent -> sent == "ATSH7E4" } > 1 }
            val session = readySession(adapter, backgroundScope)
            assertFails<ElmError.AdapterRestarted> { session.request(evc, soc) }
            assertEquals(unasked, "ATSH7E4", adapter.commands.last())
            assertEquals(positive("0D7D"), session.request(evc, soc))
            assertSetUpBefore("03222002", adapter.commands)
        }
    }

    /** Text without its prompt belongs to an answer that is still coming. */
    @Test
    fun aTextWithoutPromptSetsTheAdapterUpAgain() = runTest {
        val adapter = ScriptedAdapter.with("03222002" to "7EC056220020D7DAAAA", "03223203" to "7EC0562320302F8AAAA")
        val session = readySession(adapter, backgroundScope)
        session.request(evc, soc)
        adapter.push("7EC05622002")
        runCurrent()
        assertEquals(positive("02F8"), session.request(evc, hex("223203")))
        assertSetUpBefore("03223203", adapter.commands)
    }

    /** The space that should stop the adapter only wakes it. */
    @Test
    fun aRestartIsNoticedWhileInterrupting() = runTest {
        var isSlow = true
        val adapter = ScriptedAdapter {
            if (it == "03222002") "7EC056220020D7DAAAA".takeUnless { isSlow } else ScriptedAdapter.setting(it)
        }
        adapter.onInterrupt = "ELM327 v1.5\r\r>"
        val session = readySession(adapter, backgroundScope)
        assertFails<ElmError.Timeout> { session.request(evc, soc) }
        isSlow = false
        assertEquals(positive("0D7D"), session.request(evc, soc))
        assertSetUpBefore("03222002", adapter.commands)
    }

    @Test
    fun anInternalErrorSetsTheAdapterUpAgain() = runTest {
        var asked = 0
        val adapter = ScriptedAdapter {
            if (it != "03222002") return@ScriptedAdapter ScriptedAdapter.setting(it)
            if (++asked == 1) "ERR94" else "7EC056220020D7DAAAA"
        }
        val session = readySession(adapter, backgroundScope)
        assertEquals(ElmFailure.INTERNAL_ERROR, assertFails<ElmError.Failed> { session.request(evc, soc) }.failure)
        assertEquals(positive("0D7D"), session.request(evc, soc))
        assertSetUpBefore("03222002", adapter.commands)
    }

    @Test
    fun aGreetingIsNotTheAnswerToAnotherQuestion() = runTest {
        for (command in listOf("ATIGN", "ATDP", "STSN", "STVR")) {
            val adapter = ScriptedAdapter { if (it == command) "ELM327 v1.5" else ScriptedAdapter.setting(it) }
            val session = readySession(adapter, backgroundScope)
            assertFails<ElmError.AdapterRestarted> { session.send(command) }
        }
    }

    @Test
    fun aSetUpThatWasInterruptedStartsAgain() = runTest {
        var isStuck = false
        val adapter = ScriptedAdapter {
            when {
                it == "ATL0" && isStuck -> null
                it == "03222002" -> "7EC056220020D7D0000"
                else -> ScriptedAdapter.setting(it)
            }
        }
        val session = readySession(adapter, backgroundScope)
        adapter.push("LV RESET\r\r>")
        isStuck = true
        val request = launch { session.request(evc, soc) }
        advanceTimeBy(1.seconds)
        assertEquals("ATL0", adapter.commands.last())
        request.cancelAndJoin()
        isStuck = false
        assertEquals(positive("0D7D"), session.request(evc, soc))
        assertSetUpBefore("03222002", adapter.commands)
    }

    @Test
    fun oneCommandAtATime() = runTest {
        val adapter = SimulatedAdapter(Protocol.definition, Protocol.ze33, quirks = SimulatedQuirks(latency = 1.seconds), clock = clock)
        val session = readySession(adapter, backgroundScope)
        val replies = listOf("222002", "222003", "223203", "2104").map { send ->
            async { session.request(if (send == "2104") lbc else evc, hex(send)) }
        }
        replies.forEach { assertTrue(it.await() is DiagnosticReply.Positive) }
    }

    @Test
    fun aLostConnectionReachesEveryoneWhoWaits() = runTest {
        val adapter = ScriptedAdapter { if (it.length == 8) null else ScriptedAdapter.setting(it) }
        val session = readySession(adapter, backgroundScope)
        val waiters = List(3) { async { runCatching { session.request(evc, soc) }.exceptionOrNull() } }
        runCurrent()
        adapter.drop()
        val start = currentTime
        waiters.forEach { assertTrue(it.await() is ElmError.Disconnected) }
        assertEquals(start, currentTime)
        assertFails<ElmError.Disconnected> { session.readVoltage() }
    }

    // Links that do not say that they are lost

    @Test
    fun givesUpOnALinkThatTakesNothingMore() = runTest {
        val transport = StuckTransport(ScriptedAdapter.with())
        val session = readySession(transport, backgroundScope)
        transport.isStuck = true
        val start = currentTime
        assertFails<ElmError.Disconnected> { session.readVoltage() }
        assertEquals(5000, currentTime - start)
        assertFails<ElmError.Disconnected> { session.readVoltage() }
        assertEquals("known by now", 5000, currentTime - start)
    }

    @Test
    fun closingEndsAWriteUnderWay() = runTest {
        val transport = StuckTransport(ScriptedAdapter.with())
        val session = readySession(transport, backgroundScope)
        transport.isStuck = true
        val caller = async { runCatching { session.readVoltage() }.exceptionOrNull() }
        advanceTimeBy(1.seconds)
        val start = currentTime
        session.close()
        assertTrue(caller.await() is ElmError.Disconnected)
        assertEquals(start, currentTime)
    }

    /** A line cut in the middle would be completed by the next one. */
    @Test
    fun aCancelledCallerLeavesNoHalfLine() = runTest {
        val adapter = ScriptedAdapter.with("03222002" to "7EC056220020D7DAAAA")
        var isSlow = false
        val written = mutableListOf<String>()
        val transport = object : AdapterTransport by adapter {
            override val incoming get() = adapter.incoming
            override suspend fun write(bytes: ByteArray) {
                if (isSlow) delay(100)
                written += String(bytes)
                adapter.write(bytes)
            }
        }
        val session = readySession(transport, backgroundScope)
        isSlow = true
        val caller = launch { session.readVoltage() }
        advanceTimeBy(50)
        caller.cancelAndJoin()
        assertEquals("the line is finished, then stopped", listOf("ATRV\r", " "), written.takeLast(2))
        assertEquals(positive("0D7D"), session.request(evc, soc))
    }

    /** The time limit of the transport itself is not the cancellation of the caller. */
    @Test
    fun aTransportThatTakesTooLongToOpenIsNotReached() = runTest {
        val transport = object : AdapterTransport by ScriptedAdapter.with() {
            override suspend fun open(): Unit = withTimeout(10.seconds) { awaitCancellation() }
        }
        val session = ElmSession(transport, Protocol.definition, backgroundScope)
        val error = assertFails<ElmError.Disconnected> { session.open() }
        assertFalse((error as Throwable) is TimeoutCancellationException)
    }

    /** The turn can be held for as long as the owner reads a question. */
    @Test
    fun aCancelledCallerLeavesTheQueueAtOnce() = runTest {
        var isSlow = true
        val adapter = ScriptedAdapter {
            if (it == "03222002") "7EC056220020D7DAAAA".takeUnless { isSlow } else ScriptedAdapter.setting(it)
        }
        val session = readySession(adapter, backgroundScope)
        val holder = async { runCatching { session.request(evc, soc) } }
        runCurrent()
        val waiter = launch { session.readVoltage() }
        val next = async { session.readVoltage() }
        runCurrent()
        val start = currentTime
        waiter.cancelAndJoin()
        assertEquals(start, currentTime)
        isSlow = false
        assertTrue(holder.await().exceptionOrNull() is ElmError.Timeout)
        assertEquals(12.6, next.await()!!, 0.0)
    }

    // Listening

    /** Without its filter, the adapter would hear nothing of a van that is awake. */
    @Test
    fun neverListensWithoutAFilter() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATAR" || it.startsWith("ATCRA")) "?" else ScriptedAdapter.setting(it) }
        val session = readySession(adapter, backgroundScope)
        assertEquals(emptyList<CanFrame>(), session.listen(duration = 1.seconds))
        assertFalse(session.info.supportsMonitoring)
        assertFalse("ATMA" in adapter.commands)
    }

    /** The van was heard, even if the adapter does not stop talking properly. */
    @Test
    fun keepsTheFramesHeardWithoutAPrompt() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATMA") null else ScriptedAdapter.setting(it) }
        adapter.onInterrupt = null
        val session = readySession(adapter, backgroundScope)
        val frames = async { session.listen(duration = 1.seconds) }
        runCurrent()
        adapter.push("6540000008C2D000000\r")
        assertEquals(listOf(0x654), frames.await().map { it.id })
    }

    @Test
    fun listeningStopsAtTheFirstFrameWanted() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATMA") null else ScriptedAdapter.setting(it) }
        val session = readySession(adapter, backgroundScope)
        adapter.commands.clear()
        val frames = async { session.listen(0x654, 1.seconds) }
        runCurrent()
        adapter.push("6540000008C2D0000")
        advanceTimeBy(50)
        assertEquals("The line is not finished yet", 0, adapter.interruptions)
        adapter.push("00\r")
        assertEquals(listOf(CanFrame(0x654, hex("0000008C2D000000"))), frames.await())
        assertEquals(listOf("ATCRA654", "ATMA"), adapter.commands)
        assertEquals(1, adapter.interruptions)
        assertEquals(emptyList<String>(), adapter.vehicleCommands)
    }

    @Test
    fun listeningEndsWithTheTime() = runTest {
        val adapter = ScriptedAdapter { if (it == "ATMA") null else ScriptedAdapter.setting(it) }
        val session = readySession(adapter, backgroundScope)
        val start = currentTime
        assertEquals(emptyList<CanFrame>(), session.listen(duration = 1.5.seconds))
        assertEquals(1500, currentTime - start)
        assertTrue(session.info.supportsMonitoring)
        assertTrue("ATAR" in adapter.commands)
    }

    @Test
    fun framesReceivedBeforeAFullBufferCount() = runTest {
        val adapter = ScriptedAdapter {
            if (it == "ATMA") "6540000008C2D000000\r6540000\rBUFFER FULL" else ScriptedAdapter.setting(it)
        }
        val session = readySession(adapter, backgroundScope)
        assertEquals(CanFrame(0x654, hex("0000008C2D000000")), session.listen(0x654, 1.seconds).first())
        assertEquals("The prompt came by itself", 0, adapter.interruptions)
    }

    @Test
    fun anAdapterThatCannotListenIsAskedOnce() = runTest {
        for (refusal in listOf("?", "OK")) {
            val adapter = ScriptedAdapter { if (it == "ATMA") refusal else ScriptedAdapter.setting(it) }
            val session = readySession(adapter, backgroundScope)
            repeat(3) { assertEquals(emptyList<CanFrame>(), session.listen(duration = 1.seconds)) }
            assertFalse(session.info.supportsMonitoring)
            assertEquals(1, adapter.commands.count { it == "ATMA" })
        }
    }

    @Test
    fun listeningForgetsTheSelection() = runTest {
        val adapter = ScriptedAdapter {
            when (it) {
                "ATMA" -> "654000000000000000\rSTOPPED"
                else -> ScriptedAdapter.setting(it) ?: "7EC056220020D7D0000"
            }
        }
        val session = readySession(adapter, backgroundScope)
        session.request(evc, soc)
        session.listen(duration = 1.seconds)
        session.request(evc, soc)
        assertEquals(2, adapter.commands.count { it == "ATSH7E4" })
        assertEquals("The flow control data is still there", 1, adapter.commands.count { it == "ATFCSD300000" })
    }

    // Text

    @Test
    fun readsTheVoltage() = runTest {
        val session = readySession(ScriptedAdapter.with(), backgroundScope)
        assertEquals(12.6, session.readVoltage()!!, 0.0)
        val refusing = ScriptedAdapter { if (it == "ATRV") "?" else ScriptedAdapter.setting(it) }
        assertNull(readySession(refusing, backgroundScope).readVoltage())
    }

    @Test
    fun answersTheConsoleQuestions() = runTest {
        val session = readySession(ScriptedAdapter.with(), backgroundScope)
        assertEquals(ElmReply.Text(listOf("ELM327 v1.5")), session.send("ATI"))
    }
}
