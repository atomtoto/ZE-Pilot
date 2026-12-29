package com.atom.zepilot.core

import kotlinx.coroutines.flow.Flow

/**
 * A two-way stream of bytes to an adapter: Bluetooth or Wi-Fi in the app, simulated in the engine.
 *
 * A transport can be opened again after it closed, which is how the engine reconnects.
 */
interface AdapterTransport {
    /** Name shown to the user. */
    val label: String

    /**
     * Bytes received since the last [open]. The engine reads this property once after each [open]
     * and collects it once; it must keep what arrives before the collection starts. The flow ends,
     * with or without an exception, when the connection is lost or closed.
     */
    val incoming: Flow<ByteArray>

    /**
     * Returns once bytes can be written. Throws when the adapter cannot be reached. Must end when
     * its coroutine is cancelled or when [close] is called meanwhile, or the monitor could not stop.
     */
    suspend fun open()

    /** Throws when the connection is lost. */
    suspend fun write(bytes: ByteArray)

    /** Harmless when already closed. */
    suspend fun close()
}
