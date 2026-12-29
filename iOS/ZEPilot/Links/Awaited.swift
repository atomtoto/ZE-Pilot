/// One answer that a delegate or a handler gives later.
final class Awaited<Value: Sendable> {
    struct TimedOut: Error {}

    private var continuation: CheckedContinuation<Value, any Error>?

    /// Calls `start`, then waits for `resolve`, at most for `timeout`. A cancelled task stops waiting at once.
    func value(within timeout: Duration, after start: () -> Void = {}) async throws -> Value {
        resolve(.failure(CancellationError()))
        let timer = Task {
            try await Task.sleep(for: timeout)
            resolve(.failure(TimedOut()))
        }
        defer { timer.cancel() }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                self.continuation = continuation
                if Task.isCancelled { resolve(.failure(CancellationError())) } else { start() }
            }
        } onCancel: {
            Task { @MainActor in resolve(.failure(CancellationError())) }
        }
    }

    /// Does nothing when nobody waits any more.
    func resolve(_ result: Result<Value, any Error>) {
        let waiting = continuation
        continuation = nil
        waiting?.resume(with: result)
    }
}
