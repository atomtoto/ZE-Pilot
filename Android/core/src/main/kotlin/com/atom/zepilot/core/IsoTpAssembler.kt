package com.atom.zepilot.core

/** The frames of a reply do not make a whole message. */
sealed class IsoTpError(message: String) : Exception(message) {
    /** A frame is missing or out of order. */
    class UnexpectedSequence(val expected: Int, val received: Int) :
        IsoTpError("Expected frame number $expected, received $received")

    class Incomplete(val expected: Int, val received: Int) :
        IsoTpError("Received $received bytes out of $expected")

    class Malformed(val frame: CanFrame) : IsoTpError("Unexpected frame $frame")
}

/** Puts ISO 15765-2 messages of up to 4095 bytes back together from their CAN frames. */
object IsoTpAssembler {
    /** Messages sent by [id], in order. Frames of other computers are ignored. */
    fun assemble(frames: List<CanFrame>, id: Int): List<Bytes> {
        val messages = mutableListOf<Bytes>()
        var pending: PartialMessage? = null
        for (frame in frames) {
            if (frame.id != id) continue
            val control = frame.data.getOrNull(0) ?: throw IsoTpError.Malformed(frame)
            // Another tester's "go on" can be on the bus too: it carries no data.
            if (control shr 4 == FLOW_CONTROL) continue
            if (control shr 4 == CONSECUTIVE) {
                val message = pending ?: throw IsoTpError.Malformed(frame)
                message.append(frame)
                if (message.isComplete) {
                    messages += message.bytes
                    pending = null
                }
                continue
            }
            pending?.let { throw it.incomplete() }
            when (control shr 4) {
                SINGLE -> messages += single(frame, control and 0xF)
                FIRST -> pending = first(frame, control and 0xF)
                else -> throw IsoTpError.Malformed(frame)
            }
        }
        pending?.let { throw it.incomplete() }
        return messages
    }

    private fun single(frame: CanFrame, length: Int): Bytes {
        if (length == 0 || frame.data.size <= length) throw IsoTpError.Malformed(frame)
        return frame.data.slice(1, 1 + length)
    }

    private fun first(frame: CanFrame, highBits: Int): PartialMessage {
        if (frame.data.size != 8) throw IsoTpError.Malformed(frame)
        val length = (highBits shl 8) or frame.data[1]
        if (length < 8) throw IsoTpError.Malformed(frame)
        return PartialMessage(length, frame.data.slice(2))
    }

    /** A message whose first frame announced [length] bytes. */
    private class PartialMessage(private val length: Int, private var received: Bytes) {
        private var nextSequence = 1

        val isComplete: Boolean get() = received.size >= length

        /** The last frame is padded: only the announced length counts. */
        val bytes: Bytes get() = received.slice(0, length)

        fun append(frame: CanFrame) {
            val sequence = frame.data[0] and 0xF
            if (sequence != nextSequence) throw IsoTpError.UnexpectedSequence(nextSequence, sequence)
            nextSequence = (nextSequence + 1) and 0xF
            received += frame.data.slice(1)
        }

        fun incomplete() = IsoTpError.Incomplete(length, received.size)
    }

    private const val SINGLE = 0
    private const val FIRST = 1
    private const val CONSECUTIVE = 2
    private const val FLOW_CONTROL = 3
}
