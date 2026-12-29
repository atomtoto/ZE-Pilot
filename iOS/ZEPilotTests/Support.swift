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
    static func test(
        variant: VehicleVariant = .ze33, speed: Double = 20, link: FakeLink? = nil
    ) throws -> AppModel {
        let settings = AppSettings.empty()
        settings.variant = variant
        return AppModel(
            library: try .load(), settings: settings,
            recordings: .temporaryDirectory.appending(path: "test-\(UUID().uuidString)"), clock: .fast(speed),
            link: { $0.isDemo ? nil : link }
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

/// The demo van behind a link that the app takes for a real one.
final class FakeLink: AdapterLink {
    static let choice = AdapterChoice.wifi(host: "192.0.2.1", port: 35000)

    nonisolated let label = "Fake"
    /// Why it does not open, or nil when it does.
    var refusal: ConnectionProblem?
    private(set) var problem: ConnectionProblem?
    private(set) var openings = 0
    private let adapter: SimulatedAdapter

    init(quirks: SimulatedAdapter.Quirks = .init(), refusal: ConnectionProblem? = nil) throws {
        let van = SimulatedVan(definition: try VehicleLibrary.load().definition, variant: .ze33, scenario: .parked)
        adapter = SimulatedAdapter(van: van, quirks: quirks, clock: .fast(20))
        self.refusal = refusal
    }

    // Not on the main actor, whose delays would look like those of the adapter in the fast time of the tests.
    nonisolated var incoming: AsyncStream<[UInt8]> { get async { await adapter.incoming } }

    func open() async throws {
        openings += 1
        problem = refusal
        if let refusal { throw refusal }
        await adapter.open()
    }

    nonisolated func write(_ bytes: [UInt8]) async throws { try await adapter.write(bytes) }

    nonisolated func close() async { await adapter.close() }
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
