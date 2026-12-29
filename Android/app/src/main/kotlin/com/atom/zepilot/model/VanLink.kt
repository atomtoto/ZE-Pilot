package com.atom.zepilot.model

import com.atom.zepilot.core.AdapterTransport
import com.atom.zepilot.core.ElmSession
import com.atom.zepilot.core.MonitorEvent
import com.atom.zepilot.core.VehicleMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/** Why an adapter could not be reached, when the app knows more than "no answer". */
sealed interface LinkProblem {
    data object BluetoothOff : LinkProblem
    data object BluetoothDenied : LinkProblem
    data object BluetoothMissing : LinkProblem

    /** Android 11 and older cannot look for the adapter without it. */
    data object LocationOff : LinkProblem

    /** The device is there, but nothing in it behaves like an adapter. */
    data object NotAnAdapter : LinkProblem
    data class WifiUnreachable(val address: String) : LinkProblem
}

/** Thrown by a transport that can tell what is wrong. */
class LinkException(val problem: LinkProblem, cause: Throwable? = null) : IOException(problem.toString(), cause)

/** Makes the transport for a real adapter. The demo needs none. */
fun interface TransportFactory {
    fun create(choice: AdapterChoice): AdapterTransport

    /** Whether it can be opened now without asking the owner for anything. */
    fun isReady(choice: AdapterChoice): Boolean = true
}

/** Keeps the reason of a failure, of which the engine only passes on the message. */
private class ObservedTransport(private val transport: AdapterTransport) : AdapterTransport by transport {
    @Volatile
    var problem: LinkProblem? = null
        private set

    override suspend fun open() {
        problem = null
        try {
            transport.open()
        } catch (error: LinkException) {
            problem = error.problem
            throw error
        }
    }
}

/** One connection chosen by the owner, from [start] to [stop]. */
internal class VanLink(
    val choice: AdapterChoice,
    transport: AdapterTransport,
    private val scope: CoroutineScope,
    makeMonitor: (AdapterTransport) -> VehicleMonitor,
) {
    private val transport = ObservedTransport(transport)
    val monitor: VehicleMonitor = makeMonitor(this.transport)
    val problem: LinkProblem? get() = transport.problem

    private var events: Job? = null

    fun start(onEvent: (MonitorEvent) -> Unit) {
        // Undispatched, so that not even the first event is missed.
        events = scope.launch(start = CoroutineStart.UNDISPATCHED) { monitor.events.collect(onEvent) }
        monitor.start()
    }

    suspend fun stop() {
        events?.cancel()
        monitor.stop()
    }
}

/** Why the van could not be asked. */
enum class VanProblem {
    LOST,
    ASLEEP,
    NO_ANSWER,

    /** The app left the screen: nothing is sent in the background. */
    INTERRUPTED,
}

sealed interface VanAnswer<out T> {
    data class Success<T>(val value: T) : VanAnswer<T>
    data class Failure(val problem: VanProblem) : VanAnswer<Nothing>
}

/** For what is asked at the owner's request: faults, identification, console. */
interface VanAccess {
    /** Lends the session to [block], while the regular reading waits. */
    suspend fun <T> ask(block: suspend (ElmSession) -> T): VanAnswer<T>
}
