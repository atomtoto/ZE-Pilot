import Foundation
import Testing
import ZEPilotCore
@testable import ZEPilot

extension EngineClock {
    /// Time that runs faster, so that the tests do not wait for the van.
    static func fast(_ factor: Double) -> EngineClock {
        let date = Date.now
        let origin = ContinuousClock.now
        return EngineClock(
            now: { date.addingTimeInterval(origin.duration(to: .now) / .seconds(1) * factor) },
            sleep: { try await Task.sleep(for: .seconds($0 / factor)) }
        )
    }
}

extension AppSettings {
    /// Settings of their own, not those of the app.
    static func empty() -> AppSettings { AppSettings(defaults: .empty()) }
}

extension UserDefaults {
    static func empty() -> UserDefaults { UserDefaults(suiteName: "test.\(UUID().uuidString)") ?? .standard }
}

extension AppModel {
    static func test(variant: VehicleVariant = .ze33, speed: Double = 20) throws -> AppModel {
        let settings = AppSettings.empty()
        settings.variant = variant
        return AppModel(
            library: try .load(), settings: settings,
            recordings: .temporaryDirectory.appending(path: "test-\(UUID().uuidString)"), clock: .fast(speed)
        )
    }

    /// An app connected to a demo van.
    static func demo(_ scenario: DemoScenario, variant: VehicleVariant = .ze33) async throws -> AppModel {
        let model = try test(variant: variant)
        model.connect(to: .demo(scenario))
        try await expectEventually { model.connection.isConnected }
        return model
    }
}

/// Waits for something that the engine does in its own time.
func expectEventually(
    within limit: Duration = .seconds(20), _ comment: Comment? = nil, sourceLocation: SourceLocation = #_sourceLocation,
    _ condition: () -> Bool
) async throws {
    let end = ContinuousClock.now + limit
    while !condition() {
        try #require(ContinuousClock.now < end, comment ?? "Still not true after \(limit)", sourceLocation: sourceLocation)
        try await Task.sleep(for: .milliseconds(20))
    }
}
