import Foundation
import ZEPilotCore

/// The recordings, and the one under way.
@Observable final class Recorder {
    private(set) var recordings: [RecordingMetadata] = []
    /// The recording under way.
    private(set) var current: RecordingMetadata?
    /// What went wrong with the files, in the words of iOS.
    private(set) var errorMessage: String?

    /// The values to ask for while recording.
    let demand: Set<String>
    let demandOwner = UUID()

    @ObservationIgnored private let store: RecordingStore

    init(directory: URL, definition: VehicleDefinition) {
        store = RecordingStore(directory: directory, definition: definition)
        demand = RecordingWriter(definition: definition).demand
        Self.excludeFromBackup(directory)
    }

    static var defaultDirectory: URL { URL.applicationSupportDirectory.appending(path: "Recordings", directoryHint: .isDirectory) }

    /// What the van did stays on this device.
    private static func excludeFromBackup(_ directory: URL) {
        var directory = directory
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try? directory.setResourceValues(values)
    }

    var isRecording: Bool { current != nil }

    var hasError: Bool {
        get { errorMessage != nil }
        set { if !newValue { errorMessage = nil } }
    }

    func start(variant: VehicleVariant, isDemo: Bool, at date: Date) async {
        await attempt { current = try await store.start(variant: variant, isDemo: isDemo, at: date) }
    }

    func append(_ readings: [String: Reading], at date: Date) async {
        guard isRecording else { return }
        do {
            try await store.append(readings, at: date)
        } catch RecordingError.notRecording {
            // It was stopped while this line was on its way.
        } catch {
            errorMessage = error.localizedDescription
            await stop()
        }
    }

    func stop() async {
        guard isRecording else { return }
        current = nil
        await attempt { try await store.finish() }
        await refresh()
    }

    func refresh() async {
        await attempt { recordings = try await store.list() }
    }

    func rename(_ id: String, to name: String) async {
        await attempt { try await store.rename(id, to: name) }
        await refresh()
    }

    func delete(_ id: String) async {
        await attempt { try await store.delete(id) }
        await refresh()
    }

    func load(_ id: String) async throws -> Recording { try await store.load(id) }

    func csvURL(_ id: String) -> URL { store.csvURL(id) }

    private func attempt(_ work: () async throws -> Void) async {
        do { try await work() } catch { errorMessage = error.localizedDescription }
    }
}
