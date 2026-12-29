package com.atom.zepilot.transport

import android.content.Context
import com.atom.zepilot.core.AdapterCatalog
import com.atom.zepilot.core.AdapterTransport
import com.atom.zepilot.core.BleProfileMatcher
import com.atom.zepilot.core.GattCandidate
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.LinkException
import com.atom.zepilot.model.LinkProblem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

/** A Bluetooth LE adapter. It finds by itself where the adapter hides its serial port. */
class BleTransport(
    private val context: Context,
    private val radio: BluetoothRadio,
    private val catalog: AdapterCatalog,
    private val choice: AdapterChoice.Bluetooth,
) : AdapterTransport {
    override val label: String get() = choice.name ?: choice.address

    override var incoming: Flow<ByteArray> = emptyFlow()
        private set

    /** The link, and the characteristics that turned out to answer. */
    private class Port(val link: GattLink, val candidate: GattCandidate)

    @Volatile
    private var port: Port? = null

    override suspend fun open() {
        close()
        try {
            radio.requireReady()
            val link = GattLink.connect(context, radio.device(choice.address))
            var found: Port? = null
            try {
                found = Port(link, serialPort(link))
            } finally {
                if (found == null) link.close()
            }
            incoming = link.incoming.receiveAsFlow()
            port = found
        } catch (error: SecurityException) {
            // The permission can be taken back at any time.
            throw LinkException(LinkProblem.BluetoothDenied, error)
        }
    }

    /** Asks each candidate who it is. The first that answers with a prompt is the adapter. */
    private suspend fun serialPort(link: GattLink): GattCandidate {
        val candidates = BleProfileMatcher(catalog).candidates(link.services())
        if (candidates.isNotEmpty()) link.speedUp()
        for (candidate in candidates) {
            if (answers(link, candidate)) return candidate
            // Lost, and not silent: nothing is known about what the device is.
            if (link.isClosed) throw IOException("The link was lost")
        }
        // One with the name of an adapter is not another kind of device: it is only silent.
        val isAdapter = candidates.isNotEmpty() && choice.name?.let(catalog.names::match) != null
        throw if (isAdapter) IOException("No service answers") else LinkException(LinkProblem.NotAnAdapter)
    }

    private suspend fun answers(link: GattLink, candidate: GattCandidate): Boolean {
        val isAnswering = try {
            link.setNotifying(candidate, true)
            link.write(candidate, QUESTION)
            withTimeoutOrNull(ANSWER_TIME) {
                do { val bytes = link.incoming.receive() } while (PROMPT !in bytes)
            } != null
        } catch (_: IOException) {
            // Refused, or closed by the device: the caller looks at the link.
            false
        }
        if (!isAnswering) {
            try {
                link.setNotifying(candidate, false)
            } catch (_: IOException) {
                // It never notified.
            }
        }
        return isAnswering
    }

    override suspend fun write(bytes: ByteArray) {
        val port = port ?: throw IOException("The adapter is disconnected")
        port.link.write(port.candidate, bytes)
    }

    override suspend fun close() {
        val old = port ?: return
        port = null
        old.link.close()
    }

    private companion object {
        /** It only asks the adapter for its name, and also ends a command that was left running. */
        val QUESTION = "ATI\r".toByteArray(Charsets.US_ASCII)
        const val PROMPT = '>'.code.toByte()
        val ANSWER_TIME = 3.seconds
    }
}
