import ZEPilotCore

/// Holds the writes without response back while the queue of iOS is full: it drops what does not fit.
final class WriteGate {
    private let room = Awaited<Void>()
    private var hasWritten = false

    /// Returns when the next write may leave.
    /// - Parameter hasRoom: what iOS says. It often says no before the first write of a connection, and
    ///   only tells that there is room after a write.
    func pass(hasRoom: Bool, within timeout: Duration) async throws {
        if hasWritten, !hasRoom {
            // iOS may never tell. The answer of the adapter, or its silence, says whether the write arrived.
            do { try await room.value(within: timeout) } catch is Awaited<Void>.TimedOut {}
        }
        hasWritten = true
    }

    /// iOS has room again.
    func open() { room.resolve(.success(())) }

    /// The connection is over: nothing leaves any more, and the next one starts afresh.
    func close() {
        hasWritten = false
        room.resolve(.failure(SessionError.disconnected))
    }
}
