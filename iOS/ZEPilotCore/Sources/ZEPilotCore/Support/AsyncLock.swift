import Synchronization

/// Lets one caller at a time through, in order of arrival. An actor alone is not enough: it lets
/// other calls in at each `await`, in the middle of a dialogue with the adapter.
///
/// A caller cancelled while it waits leaves the queue at once: the turn can be held for as long as
/// the owner reads a question.
final class AsyncLock: Sendable {
    private struct Waiter {
        let id: Int
        /// Resumed with whether the turn was given.
        let continuation: CheckedContinuation<Bool, Never>
    }

    private struct State {
        var isHeld = false
        var waiters: [Waiter] = []
        var lastId = 0
        /// Callers cancelled before they joined the queue.
        var cancelled: Set<Int> = []
    }

    private let state = Mutex(State())

    /// Throws `CancellationError` when the caller is cancelled before its turn.
    func withLock<Value>(
        isolation: isolated (any Actor)? = #isolation,
        _ body: () async throws -> Value
    ) async throws -> Value {
        guard await acquire() else { throw CancellationError() }
        defer { release() }
        return try await body()
    }

    private func acquire(isolation: isolated (any Actor)? = #isolation) async -> Bool {
        let id = state.withLock { state in
            state.lastId += 1
            return state.lastId
        }
        let isGiven = await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                let isGiven = state.withLock { state -> Bool? in
                    if state.cancelled.contains(id) { return false }
                    guard state.isHeld else {
                        state.isHeld = true
                        return true
                    }
                    state.waiters.append(Waiter(id: id, continuation: continuation))
                    return nil
                }
                if let isGiven { continuation.resume(returning: isGiven) }
            }
        } onCancel: {
            let waiter = state.withLock { state -> Waiter? in
                guard let index = state.waiters.firstIndex(where: { $0.id == id }) else {
                    state.cancelled.insert(id)
                    return nil
                }
                return state.waiters.remove(at: index)
            }
            waiter?.continuation.resume(returning: false)
        }
        state.withLock { _ = $0.cancelled.remove(id) }
        return isGiven
    }

    private func release() {
        let next = state.withLock { state -> Waiter? in
            guard !state.waiters.isEmpty else {
                state.isHeld = false
                return nil
            }
            return state.waiters.removeFirst()
        }
        next?.continuation.resume(returning: true)
    }
}
