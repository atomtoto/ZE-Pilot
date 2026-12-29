package com.atom.zepilot.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.atom.zepilot.core.AdapterTransport
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.LinkException
import com.atom.zepilot.model.LinkProblem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.time.Duration.Companion.seconds

/**
 * A Wi-Fi adapter. Its network has no Internet, so the phone may keep using mobile data for
 * everything else: the socket is made on the Wi-Fi network itself.
 */
class TcpTransport(context: Context, private val choice: AdapterChoice.Wifi) : AdapterTransport {
    override val label: String get() = choice.name ?: address
    private val address = "${choice.host}:${choice.port}"
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override var incoming: Flow<ByteArray> = emptyFlow()
        private set

    /**
     * Blocking calls end when their socket is closed: they run apart from the caller, who may
     * leave. One that fails does not keep the next ones from running.
     */
    private val blocking = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var wifi: ConnectivityManager.NetworkCallback? = null

    override suspend fun open() {
        close()
        var isOpen = false
        try {
            val network = findWifi() ?: throw LinkException(LinkProblem.WifiUnreachable(address))
            val socket = network.socketFactory.createSocket()
            this.socket = socket
            // A command is a few bytes: waiting to send more at once would only slow it down.
            socket.tcpNoDelay = true
            blocking.async {
                val target = network.getAllByName(choice.host).first()
                socket.connect(InetSocketAddress(target, choice.port), CONNECTION_TIME)
            }.await()
            incoming = receive(socket)
            isOpen = true
        } catch (error: LinkException) {
            throw error
        } catch (error: IOException) {
            throw LinkException(LinkProblem.WifiUnreachable(address), error)
        } finally {
            if (!isOpen) close()
        }
    }

    /** Asking for the network, and not only looking at it, keeps the phone from leaving it. */
    private suspend fun findWifi(): Network? {
        val found = CompletableDeferred<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                found.complete(network)
            }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivity.requestNetwork(request, callback)
        wifi = callback
        return withTimeoutOrNull(NETWORK_TIME) { found.await() }
    }

    private fun receive(socket: Socket): Flow<ByteArray> {
        val received = Channel<ByteArray>(Channel.UNLIMITED)
        blocking.launch {
            try {
                val stream = socket.getInputStream()
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    received.send(buffer.copyOf(count))
                }
                received.close()
            } catch (error: IOException) {
                received.close(error)
            }
        }
        return received.receiveAsFlow()
    }

    override suspend fun write(bytes: ByteArray) {
        val socket = socket ?: throw IOException("The adapter is disconnected")
        withContext(Dispatchers.IO) { socket.getOutputStream().write(bytes) }
    }

    override suspend fun close() {
        val oldSocket = socket
        socket = null
        wifi?.let(connectivity::unregisterNetworkCallback)
        wifi = null
        try {
            oldSocket?.close()
        } catch (_: IOException) {
            // It is closed all the same.
        }
    }

    private companion object {
        const val CONNECTION_TIME = 5000
        const val BUFFER_SIZE = 4096
        val NETWORK_TIME = 4.seconds
    }
}
