import Foundation
import ZEPilotCore

/// The connection to the van: it follows what the engine reports and hands the values to their stores.
@Observable final class VehicleConnection {
    private struct Active {
        let monitor: VehicleMonitor
        let link: (any AdapterLink)?
        let tasks: [Task<Void, Never>]
    }

    /// How long the van has to answer before a value it never gave is taken for one it does not have.
    private static let discoveryTime: TimeInterval = 20

    /// The adapter in use, or the last one tried.
    private(set) var adapter: AdapterChoice?
    private(set) var state = ConnectionState.disconnected
    /// Set when the connection failed.
    private(set) var problem: ConnectionProblem?
    private(set) var isPaused = false
    private(set) var adapterInfo: AdapterInfo?
    private(set) var layouts: [String: DetectedLayout] = [:]
    private(set) var answeredEcus: Set<String> = []
    private(set) var activity = VehicleActivity.unknown
    /// kWh put into the battery by the charge since the connection.
    private(set) var energyAdded: Double?
    /// The van had enough time to give everything it has.
    private(set) var isVanKnown = false

    let values = ValueBoard()
    let bluetooth = BluetoothCentral()

    @ObservationIgnored private let library: VehicleLibrary
    @ObservationIgnored private let settings: AppSettings
    /// The time the engine works with, also for what borrows the adapter.
    @ObservationIgnored let clock: EngineClock
    @ObservationIgnored private var active: Active?
    @ObservationIgnored private var connectedSince: Date?
    @ObservationIgnored private var meter = ChargeMeter()
    @ObservationIgnored private var demands: [UUID: Set<String>] = [:]
    /// Called every second while connected, with the last readings.
    @ObservationIgnored var onTick: ([String: Reading], Date) -> Void = { _, _ in }
    /// Called when a connection ends, whatever the reason.
    @ObservationIgnored var onEnd: () -> Void = {}

    init(library: VehicleLibrary, settings: AppSettings, clock: EngineClock = .system) {
        self.library = library
        self.settings = settings
        self.clock = clock
    }

    var isConnected: Bool {
        if case .connected = state { true } else { false }
    }

    var isDemo: Bool { hasSession && adapter?.isDemo == true }

    /// From the first attempt to the end, reconnections included.
    var hasSession: Bool {
        switch state {
        case .disconnected, .failed: false
        case .connecting, .connected, .vehicleAsleep, .reconnecting: true
        }
    }

    // MARK: Controls

    func connect(to choice: AdapterChoice) {
        let previous = end()
        adapter = choice
        problem = nil
        state = .connecting(.opening)
        values.start()

        let (transport, link) = makeTransport(for: choice)
        let monitor = VehicleMonitor(
            transport: transport, definition: library.definition, variant: settings.variant,
            refreshRate: settings.refreshRate, clock: clock
        )
        let events = Task { [weak self] in
            // Two connections to the same adapter would get in each other's way.
            await previous?.stop()
            if let self { await monitor.setDemand(demand) }
            if self?.isPaused == true { await monitor.pause() }
            await monitor.start()
            for await event in monitor.events {
                guard !Task.isCancelled else { return }
                self?.handle(event)
            }
        }
        let ticks = Task { [weak self, clock] in
            while (try? await clock.sleep(1)) != nil { self?.tick() }
        }
        active = Active(monitor: monitor, link: link, tasks: [events, ticks])
    }

    func disconnect() {
        guard let monitor = end() else { return }
        state = .disconnected
        Task { await monitor.stop() }
    }

    /// Nothing is sent to the van while the app is in the background.
    func pause() {
        isPaused = true
        if let monitor = active?.monitor { Task { await monitor.pause() } }
    }

    func resume() {
        guard isPaused else { return }
        isPaused = false
        // What was current before the pause may not be any more.
        tick()
        if let monitor = active?.monitor { Task { await monitor.resume() } }
    }

    func refreshRateDidChange() {
        guard let monitor = active?.monitor else { return }
        Task { [settings] in await monitor.setRefreshRate(settings.refreshRate) }
    }

    /// Lends the adapter for the console, the fault codes and their clearing.
    func exclusive<Value: Sendable>(
        _ work: @Sendable (ElmSession) async throws -> Value
    ) async throws -> Value {
        guard let active, !isPaused else { throw SessionError.disconnected }
        return try await active.monitor.exclusive(work)
    }

    /// The lines exchanged with the adapter, without the number of the van.
    var log: [AdapterLogEntry] { active?.monitor.log.redacted() ?? [] }

    // MARK: Demand

    /// Tells which values a screen shows. The van is asked for those of all visible screens.
    func setDemand(_ ids: Set<String>?, for owner: UUID) {
        guard demands[owner] != ids else { return }
        demands[owner] = ids
        guard let monitor = active?.monitor else { return }
        Task { await monitor.setDemand(demand) }
    }

    var demand: Set<String> { demands.values.reduce(into: []) { $0.formUnion($1) } }

    // MARK: Following the engine

    private func makeTransport(for choice: AdapterChoice) -> (any AdapterTransport, (any AdapterLink)?) {
        switch choice {
        case .bluetooth(let id, let name):
            let link = BluetoothLink(id: id, name: name, central: bluetooth, catalog: library.adapters)
            return (link, link)
        case .wifi(let host, let port):
            let link = WifiLink(host: host, port: port)
            return (link, link)
        case .demo(let scenario):
            let van = SimulatedVan(definition: library.definition, variant: settings.variant, scenario: scenario)
            return (SimulatedAdapter(van: van, clock: clock), nil)
        }
    }

    /// Forgets the connection and returns what is left to stop.
    private func end() -> VehicleMonitor? {
        guard let ended = active else { return nil }
        active = nil
        ended.tasks.forEach { $0.cancel() }
        values.stop()
        adapterInfo = nil
        layouts = [:]
        answeredEcus = []
        activity = .unknown
        energyAdded = nil
        meter = ChargeMeter()
        connectedSince = nil
        isVanKnown = false
        onEnd()
        return ended.monitor
    }

    private func handle(_ event: MonitorEvent) {
        switch event {
        case .state(let state): didChange(to: state)
        case .readings(let readings): didRead(readings)
        case .layout(let ecuId, let layoutId): layouts[ecuId] = layoutId.map(DetectedLayout.known) ?? .unrecognized
        case .ecuAnswered(let ecuId): answeredEcus.insert(ecuId)
        case .log: break
        }
    }

    private func didChange(to newState: ConnectionState) {
        switch newState {
        case .connected(let info):
            adapterInfo = info
            connectedSince = connectedSince ?? clock.now()
            rememberAdapter()
        case .vehicleAsleep:
            rememberAdapter()
            readAdapterInfo()
        case .failed(let failure):
            problem = active?.link?.problem ?? ConnectionProblem(failure)
            let monitor = end()
            Task { await monitor?.stop() }
        case .disconnected, .connecting, .reconnecting: break
        }
        state = newState
    }

    private func rememberAdapter() {
        if let adapter, !adapter.isDemo { settings.lastAdapter = adapter }
    }

    /// A van asleep from the start leaves the adapter unknown: ask the adapter, not the van.
    private func readAdapterInfo() {
        guard adapterInfo == nil, let monitor = active?.monitor else { return }
        Task {
            let info = try? await monitor.exclusive { await $0.info }
            if active?.monitor === monitor, adapterInfo == nil { adapterInfo = info }
        }
    }

    private func didRead(_ readings: [Reading]) {
        let now = clock.now()
        values.apply(readings, at: now)
        activity = VehicleActivity(readings: values.readings, at: now)
        if let power = readings.first(where: { $0.signalId == SignalID.power }), let value = power.value {
            meter.add(power: value, at: power.date, isCharging: activity == .charging)
            energyAdded = meter.energy
        }
    }

    private func tick() {
        guard active != nil else { return }
        let now = clock.now()
        values.expire(at: now)
        activity = VehicleActivity(readings: values.readings, at: now)
        if let connectedSince { isVanKnown = now.timeIntervalSince(connectedSince) > Self.discoveryTime }
        if !isPaused { onTick(values.readings, now) }
    }
}

extension ConnectionProblem {
    init(_ failure: ConnectionFailure) {
        self = switch failure {
        case .transport, .adapterSilent: .silent
        case .adapterUnsupported(let command): .unsupported(command: command)
        case .lost: .lost
        }
    }
}
