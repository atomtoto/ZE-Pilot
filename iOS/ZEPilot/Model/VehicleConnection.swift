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
    @ObservationIgnored private let link: (AdapterChoice) -> (any AdapterLink)?
    @ObservationIgnored private var active: Active?
    /// The log of the connection that failed, to get help with it.
    @ObservationIgnored private var failedLog: AdapterLog?
    /// Cancels each work that borrowed the adapter.
    @ObservationIgnored private var requests: [UUID: () -> Void] = [:]
    @ObservationIgnored private var connectedSince: Date?
    @ObservationIgnored private var meter = ChargeMeter()
    @ObservationIgnored private var demands: [UUID: Set<String>] = [:]
    /// Called every second while connected, with the last readings.
    @ObservationIgnored var onTick: ([String: Reading], Date) -> Void = { _, _ in }
    /// Whether the adapter of this connection answered.
    @ObservationIgnored private var hasStarted = false
    /// Called once per connection, when its adapter first answers.
    @ObservationIgnored var onStart: () -> Void = {}
    /// Called when a connection ends, whatever the reason.
    @ObservationIgnored var onEnd: () -> Void = {}

    /// - Parameter link: replaces the link to an adapter, for the tests.
    init(
        library: VehicleLibrary, settings: AppSettings, clock: EngineClock = .system,
        link: @escaping (AdapterChoice) -> (any AdapterLink)? = { _ in nil }
    ) {
        self.library = library
        self.settings = settings
        self.clock = clock
        self.link = link
    }

    var isConnected: Bool {
        if case .connected = state { true } else { false }
    }

    /// The adapter can be asked about itself, even while the van sleeps.
    var canAskAdapter: Bool { isConnected || state == .vehicleAsleep }

    var isDemo: Bool { hasSession && adapter?.isDemo == true }

    /// A cable is in the socket. The other states mean that there is none, or that the van does not know.
    var isPluggedIn: Bool { [2, 4, 6].contains(values[SignalID.plug].value) }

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
        failedLog = nil
        adapter = choice
        problem = nil
        state = .connecting(.opening)
        hasStarted = false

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

    /// Nothing is sent to the van while the app is in the background: what borrowed the adapter is cut
    /// short, except the exchange under way.
    func pause() {
        isPaused = true
        requests.values.forEach { $0() }
        if let monitor = active?.monitor { Task { await monitor.pause() } }
    }

    func resume() {
        guard isPaused else { return }
        isPaused = false
        // What was current before the pause may not be any more.
        tick()
        if let monitor = active?.monitor { Task { await monitor.resume() } }
        // The pause may have cut this question short.
        if state == .vehicleAsleep { readAdapterInfo() }
    }

    func refreshRateDidChange() {
        guard let monitor = active?.monitor else { return }
        Task { [settings] in await monitor.setRefreshRate(settings.refreshRate) }
    }

    /// Lends the adapter for the console, the fault codes and their clearing. Throws
    /// `CancellationError` when the app leaves the screen meanwhile.
    func exclusive<Value: Sendable>(
        _ work: @escaping @Sendable (ElmSession) async throws -> Value
    ) async throws -> Value {
        guard let monitor = active?.monitor, !isPaused else { throw SessionError.disconnected }
        let request = Task { try await monitor.exclusive(work) }
        let id = UUID()
        requests[id] = request.cancel
        defer { requests[id] = nil }
        return try await withTaskCancellationHandler { try await request.value } onCancel: { request.cancel() }
    }

    /// The lines exchanged with the adapter, without the number of the van. They stay after a failure.
    var log: [AdapterLogEntry] { (active?.monitor.log ?? failedLog)?.redacted() ?? [] }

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
        if let link = link(choice) { return (link, link) }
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
        // Simulated charts could not be told apart from those of a real van.
        values.stop(keepsCharts: !isDemo)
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
            start()
            adapterInfo = info
            connectedSince = connectedSince ?? clock.now()
            rememberAdapter()
        case .vehicleAsleep:
            start()
            rememberAdapter()
            readAdapterInfo()
        case .failed(let failure):
            problem = ConnectionProblem(failure, link: active?.link?.problem)
            let monitor = end()
            failedLog = monitor?.log
            Task { await monitor?.stop() }
        case .disconnected, .connecting, .reconnecting: break
        }
        state = newState
    }

    /// The connection works: what the one before left makes room for it.
    private func start() {
        guard !hasStarted else { return }
        hasStarted = true
        values.start()
        onStart()
    }

    private func rememberAdapter() {
        if let adapter, !adapter.isDemo { settings.lastAdapter = adapter }
    }

    /// A van asleep from the start leaves the adapter unknown: ask the adapter, not the van.
    private func readAdapterInfo() {
        guard adapterInfo == nil, let monitor = active?.monitor else { return }
        Task {
            let info = try? await exclusive { await $0.info }
            if active?.monitor === monitor, adapterInfo == nil { adapterInfo = info }
        }
    }

    private func didRead(_ readings: [Reading]) {
        let now = clock.now()
        values.apply(readings, at: now)
        activity = VehicleActivity(readings: values.readings, at: now)
        if let power = readings.first(where: { $0.signalId == SignalID.power }) {
            meter.add(power, at: now, isCharging: activity == .charging)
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
    /// - Parameter link: what the link knows of the failure, usually more precise. Its silence is not:
    ///   that is how the last attempt to come back to a lost adapter ends.
    init(_ failure: ConnectionFailure, link: ConnectionProblem?) {
        if let link, !(failure == .lost && link == .silent) {
            self = link
            return
        }
        self = switch failure {
        case .transport, .adapterSilent: .silent
        case .adapterUnsupported(let command): .unsupported(command: command)
        case .lost: .lost
        }
    }
}
