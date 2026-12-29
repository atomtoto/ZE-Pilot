import Foundation
import ZEPilotCore

/// The state of the battery as a plain text, for a workshop or a buyer. Only current values are in it.
struct BatteryReport {
    struct Line {
        let name: String
        let value: String
        let reliability: String
    }

    let appVersion: String
    let date: Date
    let vanName: String
    let isDemo: Bool
    let adapter: String
    let layout: String
    /// The identification number, only when the owner wants it.
    let vin: String?
    let lines: [Line]
    let cells: [CellSummary.Cell]

    var text: String {
        var header = [
            String(localized: "ZE Pilot battery report"),
            "ZE Pilot \(appVersion)",
            date.formatted(date: .long, time: .shortened),
            isDemo ? "\(vanName) (\(String(localized: "Demo")))" : vanName,
            Self.pair(String(localized: "Adapter"), adapter),
            Self.pair(String(localized: "Battery type"), layout),
        ]
        if let vin { header.append(vin) }
        let values = lines.map { "\(Self.pair($0.name, $0.value)) [\($0.reliability)]" }
        // Always with a point, so that a spreadsheet reads them in any language.
        let voltages = cells.compactMap { cell in
            cell.voltage.map { "\(cell.number),\($0.formatted(.number.precision(.fractionLength(3)).locale(Locale(identifier: "en_US_POSIX"))))" }
        }
        let table = voltages.isEmpty ? [] : ["cell,voltage_V"] + voltages
        return [header, values, table].filter { !$0.isEmpty }.map { $0.joined(separator: "\n") }.joined(separator: "\n\n") + "\n"
    }

    /// French puts a no-break space before the colon.
    private static func pair(_ name: String, _ value: String) -> String {
        name + (AppLanguage.current == .fr ? "\u{A0}: " : ": ") + value
    }
}

extension BatteryReport {
    init(model: AppModel, formatter: ValueFormatter, includesVin: Bool, date: Date = .now) {
        let connection = model.connection
        let vanName = model.variant?.name ?? ""
        appVersion = Bundle.main.version
        self.date = date
        self.vanName = vanName
        isDemo = connection.isDemo
        adapter = [connection.adapter?.name, connection.adapterInfo?.elmVersion].compactMap(\.self).joined(separator: ", ")
        layout = model.batteryTypeName ?? String(localized: "Not recognised")
        vin = includesVin ? connection.values[SignalID.vin].text : nil
        lines = model.library.signals(in: .battery).filter { !$0.isArray }.compactMap { signal in
            let store = connection.values[signal.id]
            guard store.isCurrent else { return nil }
            let reliability = signal.evidence(for: model.settings.variant, layouts: connection.layouts)
            return Line(
                name: signal.name.local, value: formatter.text(store.value, store.text, of: signal),
                reliability: String(localized: reliability.title(vanName: vanName))
            )
        }
        cells = CellSummary(values: connection.values, count: model.variant?.cells ?? 0).cells
    }
}

extension Bundle {
    /// `0.1 (1)`.
    var version: String {
        let version = object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        let build = object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? ""
        return "\(version) (\(build))"
    }
}
