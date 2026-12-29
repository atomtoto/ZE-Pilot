import Foundation

/// What the list of recordings shows. Kept in a small JSON file next to the CSV.
public struct RecordingMetadata: Hashable, Identifiable, Codable, Sendable {
    public let id: String
    /// Given by the owner.
    public internal(set) var name: String?
    public let start: Date
    /// Seconds.
    public internal(set) var duration: TimeInterval
    public let variant: VehicleVariant
    /// Made with the demo van.
    public let isDemo: Bool
    /// Nil while recording.
    public internal(set) var summary: RecordingSummary?
}

/// The recordings, in a folder the app chooses. An actor, so that the files never block the screen.
public actor RecordingStore {
    private struct Active {
        let id: String
        let start: Date
        let file: FileHandle
        /// The second of the last line written.
        var lastSecond: Int?
    }

    /// How early a timer may fire without losing the line of its second.
    private static let earliness: TimeInterval = 0.2

    private let directory: URL
    private let writer: RecordingWriter
    private var active: Active?

    public init(directory: URL, definition: VehicleDefinition) {
        self.directory = directory
        writer = RecordingWriter(definition: definition)
    }

    // MARK: Recording

    /// Starts a recording. The metadata is written first, so that a crash loses at most one line.
    public func start(variant: VehicleVariant, isDemo: Bool, at date: Date) throws -> RecordingMetadata {
        guard active == nil else { throw RecordingError.alreadyRecording }
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let metadata = RecordingMetadata(
            id: UUID().uuidString.lowercased(), name: nil, start: date, duration: 0,
            variant: variant, isDemo: isDemo, summary: nil
        )
        try save(metadata)
        let url = csvURL(metadata.id)
        try Data(writer.header.utf8).write(to: url)
        let file = try FileHandle(forWritingTo: url)
        try file.seekToEnd()
        active = Active(id: metadata.id, start: date, file: file)
        return metadata
    }

    /// Adds a line, at most one per second: call it as often as convenient.
    public func append(_ readings: [String: Reading], at date: Date) throws {
        guard var recording = active else { throw RecordingError.notRecording }
        let elapsed = date.timeIntervalSince(recording.start)
        guard elapsed >= 0 else { return }
        let second = Int((elapsed + Self.earliness).rounded(.down))
        if let last = recording.lastSecond, second <= last { return }
        try recording.file.write(contentsOf: Data(writer.line(at: date, since: recording.start, readings: readings).utf8))
        recording.lastSecond = second
        active = recording
    }

    @discardableResult
    public func finish() throws -> RecordingMetadata {
        guard let recording = active else { throw RecordingError.notRecording }
        active = nil
        try recording.file.close()
        let finished = try completed(try metadata(recording.id))
        try save(finished)
        return finished
    }

    // MARK: Library

    /// The recordings, newest first, without the one under way. One that a crash cut short is
    /// completed from its CSV.
    public func list() throws -> [RecordingMetadata] {
        guard FileManager.default.fileExists(atPath: directory.path) else { return [] }
        return try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
            .filter { $0.pathExtension == "json" }
            .map { $0.deletingPathExtension().lastPathComponent }
            .filter { $0 != active?.id }
            .compactMap { id in
                // One damaged file must not hide the others.
                guard let found = try? metadata(id) else { return nil }
                if found.summary != nil { return found }
                guard let recovered = try? completed(found) else { return nil }
                // On a full phone it is listed all the same, and completed again next time.
                try? save(recovered)
                return recovered
            }
            .sorted { $0.start > $1.start }
    }

    public func load(_ id: String) throws -> Recording {
        try requireExists(id)
        return try RecordingReader.read(String(decoding: Data(contentsOf: csvURL(id)), as: UTF8.self))
    }

    /// An empty name goes back to none.
    @discardableResult
    public func rename(_ id: String, to name: String) throws -> RecordingMetadata {
        var metadata = try metadata(id)
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        metadata.name = name.isEmpty ? nil : name
        try save(metadata)
        return metadata
    }

    public func delete(_ id: String) throws {
        try requireExists(id)
        if active?.id == id {
            try active?.file.close()
            active = nil
        }
        try FileManager.default.removeItem(at: jsonURL(id))
        try FileManager.default.removeItem(at: csvURL(id))
    }

    /// The file to share.
    public nonisolated func csvURL(_ id: String) -> URL {
        directory.appending(path: "\(id).csv")
    }

    // MARK: Files

    private func jsonURL(_ id: String) -> URL {
        directory.appending(path: "\(id).json")
    }

    private func requireExists(_ id: String) throws {
        guard FileManager.default.fileExists(atPath: jsonURL(id).path) else { throw RecordingError.notFound(id: id) }
    }

    private func metadata(_ id: String) throws -> RecordingMetadata {
        try requireExists(id)
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return try decoder.decode(RecordingMetadata.self, from: Data(contentsOf: jsonURL(id)))
    }

    private func save(_ metadata: RecordingMetadata) throws {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        try encoder.encode(metadata).write(to: jsonURL(metadata.id), options: .atomic)
    }

    private func completed(_ metadata: RecordingMetadata) throws -> RecordingMetadata {
        var metadata = metadata
        let summary = RecordingSummary(try load(metadata.id))
        metadata.summary = summary
        metadata.duration = summary.duration
        return metadata
    }
}
