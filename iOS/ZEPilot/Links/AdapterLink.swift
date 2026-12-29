import ZEPilotCore

/// A real link to an adapter. The engine only reports that opening it failed: `problem` says why, so
/// that the app can tell the owner what to do.
protocol AdapterLink: AdapterTransport {
    @MainActor var problem: ConnectionProblem? { get }
}
