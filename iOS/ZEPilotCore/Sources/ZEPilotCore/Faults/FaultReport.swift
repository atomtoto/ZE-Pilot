import Foundation

/// The faults of the whole van at one moment.
public struct FaultReport: Hashable, Sendable {
    public struct Entry: Hashable, Sendable {
        public let ecu: EcuDefinition
        public let result: EcuScanResult
    }

    public let date: Date
    public let variant: VehicleVariant
    public let variantName: String
    /// Made on the simulated van.
    public let isDemo: Bool
    /// Kilometres, when the dashboard gave them.
    public let odometer: Double?
    /// One per computer, in the order of the definition.
    public let entries: [Entry]

    public var faults: [Fault] {
        entries.flatMap { entry -> [Fault] in
            if case .faults(let faults) = entry.result { faults } else { [] }
        }
    }

    /// A plain text to keep or to send to a garage.
    public func text(_ language: AppLanguage, timeZone: TimeZone = .current) -> String {
        let words = ReportWords(language: language)
        let vanName = isDemo ? "\(variantName) (\(words.demo))" : variantName
        var lines = [words.title, date.formatted(Self.dateStyle(timeZone)), vanName]
        if let odometer { lines.append(words.odometer(Int(odometer.rounded()))) }
        for entry in entries {
            let name = entry.ecu.name.text(in: language)
            lines.append("")
            switch entry.result {
            case .none: lines.append(words.pair(name, words.noFault))
            case .noAnswer: lines.append(words.pair(name, words.noAnswer))
            case .refused(let code): lines.append(words.pair(name, words.refused(code)))
            case .unreadable: lines.append(words.pair(name, words.unreadable))
            case .faults(let faults):
                lines.append(name)
                lines += faults.map { "- " + words.describe($0) }
            }
        }
        return lines.joined(separator: "\n") + "\n"
    }

    /// `2026-12-29 11:03`, the same in every language.
    private static func dateStyle(_ timeZone: TimeZone) -> Date.VerbatimFormatStyle {
        Date.VerbatimFormatStyle(
            format: """
            \(year: .padded(4))-\(month: .twoDigits)-\(day: .twoDigits) \
            \(hour: .twoDigits(clock: .twentyFourHour, hourCycle: .zeroBased)):\(minute: .twoDigits)
            """,
            timeZone: timeZone, calendar: Calendar(identifier: .gregorian)
        )
    }
}

/// The words of a report. They are here because the text is built in the engine, the same for both apps.
private struct ReportWords {
    let language: AppLanguage

    private func pick(_ en: String, _ fr: String) -> String {
        LocalizedText(en: en, fr: fr).text(in: language)
    }

    var title: String { pick("ZE Pilot fault report", "Rapport de défauts ZE Pilot") }
    var demo: String { pick("Demo", "Démo") }
    var noFault: String { pick("no fault", "aucun défaut") }
    var noAnswer: String { pick("no answer", "pas de réponse") }
    var unreadable: String { pick("answer not understood", "réponse non comprise") }

    func odometer(_ distance: Int) -> String { pair(pick("Odometer", "Compteur"), "\(distance) km") }

    func refused(_ code: NegativeCode) -> String {
        pick("refused", "refus") + " (\(Hex.string([code.value])))"
    }

    /// French puts a no-break space before the colon.
    func pair(_ name: String, _ value: String) -> String {
        name + pick(": ", "\u{A0}: ") + value
    }

    func describe(_ fault: Fault) -> String {
        let title = fault.title?.text(in: language) ?? pick("no published description", "pas de description publiée")
        let state = [
            fault.isActive ? pick("present now", "présent") : nil,
            fault.isStored ? pick("stored", "mémorisé") : nil,
            fault.highVoltage ? pick("high voltage", "haute tension") : nil,
        ].compactMap(\.self)
        let text = [title, fault.failure?.text(in: language)].compactMap(\.self).joined(separator: ", ")
        return "\(fault.codeText) \(text)" + (state.isEmpty ? "" : " (\(state.joined(separator: ", ")))")
    }
}
