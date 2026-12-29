import Foundation
import Testing
@testable import ZEPilotCore

/// The demo van, its adapter and a session, in virtual time.
struct Harness: Sendable {
    let time: VirtualTime
    let adapter: SimulatedAdapter
    let session: ElmSession
    let definition = VehicleDefinition.kangoo

    static func run(
        _ variant: VehicleVariant = .ze33,
        _ scenario: DemoScenario = .parked,
        definition: VehicleDefinition = .kangoo,
        quirks: SimulatedAdapter.Quirks = .init(),
        _ body: @escaping @Sendable (Harness) async throws -> Void
    ) async throws {
        try await VirtualTime.run { time in
            let van = SimulatedVan(definition: definition, variant: variant, scenario: scenario)
            let adapter = SimulatedAdapter(van: van, quirks: quirks, clock: time.clock)
            let session = ElmSession(transport: adapter, definition: definition, clock: time.clock)
            let harness = Harness(time: time, adapter: adapter, session: session)
            try await body(harness)
        }
    }

    func connect() async throws {
        try await session.open()
        try await session.initialize()
    }

    func request(_ ecuId: String, _ hex: String) async throws -> DiagnosticReply {
        try await session.request(definition[ecu: ecuId], bytes(hex))
    }

    /// Lines sent to the adapter since the last call to `forget`.
    var sent: [String] { session.log.sent }

    /// - Parameter definition: what the app believes, when it must differ from what the van does.
    func monitor(
        _ variant: VehicleVariant = .ze33, rate: RefreshRate = .normal, definition: VehicleDefinition = .kangoo
    ) -> MonitorProbe {
        MonitorProbe(monitor: VehicleMonitor(
            transport: adapter, definition: definition, variant: variant, refreshRate: rate, clock: time.clock
        ), time: time)
    }
}

extension AdapterLog {
    var sent: [String] { entries.filter { $0.direction == .sent }.map(\.text) }

    /// Requests meant for the van, as opposed to commands for the adapter.
    var vehicleRequests: [String] { sent.filter { !$0.hasPrefix("AT") && !$0.hasPrefix("ST") && $0 != "(space)" } }

    /// When a request was sent, in seconds since the start of the test.
    func times(of request: String) -> [TimeInterval] {
        entries.filter { $0.direction == .sent && $0.text.contains(request) }
            .map { $0.date.timeIntervalSince(VirtualTime.start) }
    }
}

/// Follows the events of a monitor.
actor MonitorProbe {
    nonisolated let monitor: VehicleMonitor
    private let time: VirtualTime
    private(set) var states: [ConnectionState] = []
    private(set) var batches: [[Reading]] = []
    private(set) var layouts: [String: String?] = [:]
    private(set) var answered: [String] = []
    private(set) var logCount = 0
    /// Every line sent, which the log only keeps for a while.
    private(set) var sent: [String] = []
    private(set) var isFinished = false
    private var isFollowing = false

    init(monitor: VehicleMonitor, time: VirtualTime) {
        self.monitor = monitor
        self.time = time
    }

    /// Starts the monitor and follows it for some virtual time.
    func run(for duration: TimeInterval) async throws {
        if !isFollowing {
            isFollowing = true
            _ = time.clock.background {
                for await event in self.monitor.events { await self.handle(event) }
                await self.finish()
            }
            await monitor.start()
        }
        try await time.sleep(duration)
    }

    private func finish() { isFinished = true }

    private func handle(_ event: MonitorEvent) {
        switch event {
        case .state(let state): states.append(state)
        case .readings(let readings): batches.append(readings)
        case .layout(let ecuId, let layoutId): layouts[ecuId] = .some(layoutId)
        case .ecuAnswered(let ecuId): answered.append(ecuId)
        case .log(let entry):
            logCount += 1
            if entry.direction == .sent { sent.append(entry.text) }
        }
    }

    func value(_ id: String) async -> Double? {
        await monitor.readings.freshValue(id, at: time.now)
    }

    var vehicleRequests: [String] { sent.filter { $0.first?.isNumber == true } }

    var isConnected: Bool {
        if case .connected = states.last { true } else { false }
    }
}
