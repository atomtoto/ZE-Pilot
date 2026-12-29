import Foundation

/// The content of a recording.
public struct Recording: Hashable, Sendable {
    public struct Row: Hashable, Sendable {
        public let date: Date
        /// Seconds since the start.
        public let elapsed: TimeInterval
        /// One per column, nil when there was no current value.
        public let values: [Double?]
    }

    public let columns: [RecordingColumn]
    public let rows: [Row]

    /// The values of a column with their time, without the gaps.
    public func series(_ columnId: String) -> [(elapsed: TimeInterval, value: Double)] {
        guard let index = columns.firstIndex(where: { $0.id == columnId }) else { return [] }
        return rows.compactMap { row in row.values[index].map { (row.elapsed, $0) } }
    }
}

public enum RecordingError: Error, Hashable, Sendable {
    /// The file does not start like a recording.
    case notARecording
    case notFound(id: String)
    /// A recording is already under way.
    case alreadyRecording
    case notRecording
}

public enum RecordingReader {
    /// Reads a CSV file back. Lines that are cut or damaged are left out.
    public static func read(_ text: String) throws(RecordingError) -> Recording {
        let rows = CsvFormat.rows(of: text)
        let fixed = RecordingWriter.fixedTitles
        guard let titles = rows.first, titles.starts(with: fixed) else { throw .notARecording }
        let columns = titles.dropFirst(fixed.count).map(RecordingColumn.init(title:))
        return Recording(columns: columns, rows: rows.dropFirst().compactMap { fields in
            guard fields.count == titles.count, let date = CsvFormat.date(from: fields[0]),
                  let elapsed = Double(fields[1]) else { return nil }
            return Recording.Row(date: date, elapsed: elapsed, values: fields.dropFirst(fixed.count).map { Double($0) })
        })
    }
}
