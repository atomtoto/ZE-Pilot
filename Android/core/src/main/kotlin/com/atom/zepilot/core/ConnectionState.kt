package com.atom.zepilot.core

enum class ConnectionStep { OPENING, IDENTIFYING_ADAPTER, LOOKING_FOR_VAN }

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val step: ConnectionStep) : ConnectionState
    data class Connected(val adapter: AdapterInfo) : ConnectionState

    /** The bus is silent. Nothing is asked, so as not to wake the van or keep it awake. */
    data object VehicleAsleep : ConnectionState
    data class Reconnecting(val attempt: Int) : ConnectionState
    data class Failed(val failure: ConnectionFailure) : ConnectionState
}

sealed interface ConnectionFailure {
    /** The transport could not be opened. */
    data class Transport(val message: String?) : ConnectionFailure
    data object AdapterSilent : ConnectionFailure
    data class AdapterUnsupported(val command: String) : ConnectionFailure

    /** The connection dropped and could not be restored. */
    data object Lost : ConnectionFailure
}

/** Everything that [VehicleMonitor] reports, in order. */
sealed interface MonitorEvent {
    data class State(val state: ConnectionState) : MonitorEvent
    data class Readings(val readings: List<Reading>) : MonitorEvent

    /** Version found for a computer. Null when it is none of the known ones. */
    data class Layout(val ecuId: String, val layoutId: String?) : MonitorEvent

    /** First answer of a computer on this connection. */
    data class EcuAnswered(val ecuId: String) : MonitorEvent
    data class Log(val entry: AdapterLogEntry) : MonitorEvent
}
