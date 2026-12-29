public enum ConnectionStep: String, Hashable, Sendable {
    case opening, identifyingAdapter, lookingForVan
}

public enum ConnectionFailure: Error, Hashable, Sendable {
    /// The link could not be opened. The message comes from the transport.
    case transport(message: String)
    case adapterSilent
    case adapterUnsupported(command: String)
    /// The link broke and could not be opened again.
    case lost
}

public enum ConnectionState: Hashable, Sendable {
    case disconnected
    case connecting(ConnectionStep)
    case connected(AdapterInfo)
    /// The adapter works but the van sleeps: nothing is asked, so as not to wake it.
    case vehicleAsleep
    case reconnecting(attempt: Int)
    case failed(ConnectionFailure)
}

/// What a `VehicleMonitor` reports.
public enum MonitorEvent: Sendable {
    case state(ConnectionState)
    /// New readings, in the order of the definition, with those calculated from them.
    case readings([Reading])
    /// The version of a computer was found, or is unknown when `layoutId` is nil: the values that
    /// depend on it are not asked for.
    case layout(ecuId: String, layoutId: String?)
    /// A computer answered for the first time on this connection.
    case ecuAnswered(ecuId: String)
    case log(AdapterLogEntry)
}
