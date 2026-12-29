import Foundation

/// A column of a recording.
public struct RecordingColumn: Hashable, Identifiable, Sendable {
    public let id: String
    public let unit: String?

    /// `battery.voltage (V)`.
    var title: String { unit.map { "\(id) (\($0))" } ?? id }

    init(id: String, unit: String?) {
        self.id = id
        self.unit = unit
    }

    init(title: String) {
        if let match = title.wholeMatch(of: /(.+) \((.*)\)/) {
            self.init(id: String(match.output.1), unit: String(match.output.2))
        } else {
            self.init(id: title, unit: nil)
        }
    }
}

/// Turns readings into the lines of a CSV file. `RecordingStore` writes them.
public struct RecordingWriter: Sendable {
    static let fixedTitles = ["time_iso8601", "elapsed_s"]

    public let columns: [RecordingColumn]

    /// Every number that is always asked for, then those worth plotting that depend on the van.
    public init(definition: VehicleDefinition) {
        let always = definition.requests.filter { $0.demand == .always }.flatMap(\.signals)
            .filter { $0.kind == .number && $0.array == nil }
            .map { RecordingColumn(id: $0.id, unit: $0.unit) }
        let derived = [DerivedSignal.power, .cellMinimum, .cellMaximum].map { RecordingColumn(id: $0.id, unit: $0.unit) }
        let others = [
            KnownSignal.mainsPower, KnownSignal.torque, KnownSignal.statorTemperature, KnownSignal.batteryComputerSoc,
        ].map { id in RecordingColumn(id: id, unit: definition.origins(of: id).first?.signal.unit) }
        columns = always + derived + others
    }

    /// The values to ask for while recording: give them to `VehicleMonitor.setDemand`.
    public var demand: Set<String> { Set(columns.map(\.id)) }

    var header: String {
        CsvFormat.line(Self.fixedTitles + columns.map(\.title))
    }

    /// A value that is not current leaves its field empty: an old number is never written again.
    func line(at date: Date, since start: Date, readings: [String: Reading]) -> String {
        let values = columns.map { readings.freshValue($0.id, at: date).map(CsvFormat.number) ?? "" }
        return CsvFormat.line([CsvFormat.date(date), CsvFormat.number(date.timeIntervalSince(start))] + values)
    }
}
