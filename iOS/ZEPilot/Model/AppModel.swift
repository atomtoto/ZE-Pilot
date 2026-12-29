import Foundation
import ZEPilotCore

/// Everything the screens share.
@Observable final class AppModel {
    let library: VehicleLibrary
    let settings: AppSettings
    let connection: VehicleConnection
    let recorder: Recorder
    let faults: FaultsModel
    let console: ConsoleModel

    @ObservationIgnored private let clock: EngineClock

    init(
        library: VehicleLibrary, settings: AppSettings = AppSettings(),
        recordings: URL = Recorder.defaultDirectory, clock: EngineClock = .system
    ) {
        self.library = library
        self.settings = settings
        self.clock = clock
        connection = VehicleConnection(library: library, settings: settings, clock: clock)
        recorder = Recorder(directory: recordings, definition: library.definition)
        faults = FaultsModel(definition: library.definition, connection: connection)
        console = ConsoleModel(definition: library.definition, connection: connection)
        connection.onTick = { [recorder] readings, date in
            Task { await recorder.append(readings, at: date) }
        }
        connection.onEnd = { [weak self] in
            Task { await self?.stopRecording() }
        }
    }

    var variant: VariantDefinition? { library.definition.variant(settings.variant) }

    var units: UnitPreferences { UnitPreferences(distance: settings.distance, temperature: settings.temperature) }

    /// The battery the battery computer recognised itself as, or nil when it is not known.
    var batteryTypeName: String? {
        guard let ecu = library.definition.ecu("lbc"), case .known(let id) = connection.layouts[ecu.id] else { return nil }
        return ecu.layouts.first { $0.id == id }?.name.local
    }

    /// Whether a computer answered on this connection. Nil when it was not asked.
    func hasAnswered(_ ecu: EcuDefinition) -> Bool? {
        guard connection.hasSession else { return nil }
        if connection.answeredEcus.contains(ecu.id) { return true }
        return faults.results.first { $0.id == ecu.id }.map { $0.result != .noAnswer }
    }

    /// The screen stays on while recording, and while connected when the owner wants it.
    var needsScreen: Bool {
        recorder.isRecording || settings.keepsScreenOn && connection.isConnected
    }

    // MARK: Connection

    func connect(to choice: AdapterChoice) {
        faults.reset()
        console.clear()
        connection.connect(to: choice)
    }

    /// Connects to the last adapter, if the owner wants it, when the app opens.
    func connectAutomatically() {
        guard settings.hasSeenWelcome, settings.connectsAutomatically, !connection.hasSession,
              let adapter = settings.lastAdapter else { return }
        connect(to: adapter)
    }

    /// The app leaves the screen: nothing may be sent any more.
    func didEnterBackground() {
        faults.cancelScan()
        connection.pause()
    }

    func willEnterForeground() { connection.resume() }

    /// The demo van is of the chosen version. A real one is not changed by the choice.
    func variantDidChange() {
        if connection.isDemo, let demo = connection.adapter { connect(to: demo) }
    }

    // MARK: Recording

    func startRecording() async {
        guard connection.isConnected else { return }
        await recorder.start(variant: settings.variant, isDemo: connection.isDemo, at: clock.now())
        guard recorder.isRecording else { return }
        // The connection may have ended while the file was being made.
        guard connection.hasSession else { return await stopRecording() }
        connection.setDemand(recorder.demand, for: recorder.demandOwner)
    }

    func stopRecording() async {
        connection.setDemand(nil, for: recorder.demandOwner)
        await recorder.stop()
    }
}
