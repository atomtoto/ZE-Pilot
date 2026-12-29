import Foundation

/// Time as the engine sees it. It is injected so that the tests never wait for real.
public struct EngineClock: Sendable {
    /// The current date. It must never go back, or readings and polls would be dated wrongly.
    public let now: @Sendable () -> Date
    public let sleep: @Sendable (TimeInterval) async throws -> Void
    /// Where the engine runs its own tasks, or nil for the usual threads. Tests give a serial
    /// executor, which lets them move time only when the engine has nothing left to do.
    let executor: (any TaskExecutor)?

    public init(
        now: @escaping @Sendable () -> Date,
        sleep: @escaping @Sendable (TimeInterval) async throws -> Void,
        executor: (any TaskExecutor)? = nil
    ) {
        self.now = now
        self.sleep = sleep
        self.executor = executor
    }

    /// The phone's date when the app started plus the time elapsed since: unlike `Date()`, it does
    /// not jump when the phone corrects its clock.
    public static let system: EngineClock = {
        let date = Date()
        let origin = ContinuousClock.now
        return EngineClock(
            now: { date.addingTimeInterval(origin.duration(to: .now) / .seconds(1)) },
            sleep: { try await Task.sleep(for: .seconds($0)) }
        )
    }()

    func background(_ operation: @escaping @Sendable () async -> Void) -> Task<Void, Never> {
        Task(executorPreference: executor, operation: operation)
    }
}
