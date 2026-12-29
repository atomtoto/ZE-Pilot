import Foundation
import Synchronization
@testable import ZEPilotCore

/// Runs every task of a test on one queue, and moves the time to the next deadline only when the
/// queue is empty, that is when nothing can happen before it. No test waits for real, and a slow
/// machine cannot make a timeout fire too early.
final class VirtualTime: TaskExecutor {
    private struct Sleeper {
        let id: Int
        let wake: Date
        let continuation: CheckedContinuation<Void, any Error>
    }

    private struct State {
        var now = VirtualTime.start
        var sleepers: [Sleeper] = []
        var cancelled: Set<Int> = []
        var lastId = 0
        var pendingJobs = 0
        var isOver = false
    }

    static let start = Date(timeIntervalSince1970: 1_767_000_000)
    /// A test that is still waiting after this long waits for something that never comes.
    private static let limit: TimeInterval = 24 * 3600

    private let queue = DispatchQueue(label: "virtual-time")
    private let state = Mutex(State())

    var now: Date { state.withLock(\.now) }
    var elapsed: TimeInterval { now.timeIntervalSince(Self.start) }

    var clock: EngineClock {
        EngineClock(now: { self.now }, sleep: { try await self.sleep($0) }, executor: self)
    }

    /// Runs a test body in virtual time. What it leaves running stops with it.
    static func run(_ body: @escaping @Sendable (VirtualTime) async throws -> Void) async throws {
        let time = VirtualTime()
        defer { time.state.withLock { $0.isOver = true } }
        try await Task(executorPreference: time) { try await body(time) }.value
    }

    func sleep(_ duration: TimeInterval) async throws {
        let id = state.withLock { state in
            state.lastId += 1
            return state.lastId
        }
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let isCancelled = state.withLock { state in
                    if state.cancelled.remove(id) != nil { return true }
                    let wake = state.now.addingTimeInterval(max(0, duration))
                    state.sleepers.append(Sleeper(id: id, wake: wake, continuation: continuation))
                    return false
                }
                if isCancelled { continuation.resume(throwing: CancellationError()) }
            }
        } onCancel: {
            let sleeper = state.withLock { state -> Sleeper? in
                guard let index = state.sleepers.firstIndex(where: { $0.id == id }) else {
                    state.cancelled.insert(id)
                    return nil
                }
                return state.sleepers.remove(at: index)
            }
            sleeper?.continuation.resume(throwing: CancellationError())
        }
    }

    func enqueue(_ job: consuming ExecutorJob) {
        let job = UnownedJob(job)
        state.withLock { $0.pendingJobs += 1 }
        queue.async {
            job.runSynchronously(on: self.asUnownedTaskExecutor())
            self.finishJob()
        }
    }

    private func finishJob() {
        let next = state.withLock { state -> Sleeper? in
            state.pendingJobs -= 1
            guard state.pendingJobs == 0, !state.isOver,
                  let next = state.sleepers.min(by: { ($0.wake, $0.id) < ($1.wake, $1.id) }),
                  next.wake.timeIntervalSince(Self.start) < Self.limit else { return nil }
            state.sleepers.removeAll { $0.id == next.id }
            state.now = max(state.now, next.wake)
            return next
        }
        next?.continuation.resume()
    }
}
