import Foundation

/// The values the app calculates from those of the van.
public enum DerivedSignal: String, CaseIterable, Identifiable, Sendable {
    /// Positive while the van uses energy, negative while it brakes or charges.
    case power = "derived.power"
    case cellMinimum = "derived.cell.min"
    case cellMaximum = "derived.cell.max"
    case cellAverage = "derived.cell.average"
    case cellDelta = "derived.cell.delta"
    case cellMinimumIndex = "derived.cell.minIndex"
    case cellMaximumIndex = "derived.cell.maxIndex"
    case cellSum = "derived.cell.sum"
    /// How many cells have a current voltage.
    case cellCount = "derived.cell.count"

    public var id: String { rawValue }

    public var name: LocalizedText {
        switch self {
        case .power: LocalizedText(en: "Battery power", fr: "Puissance de la batterie")
        case .cellMinimum: LocalizedText(en: "Lowest cell voltage", fr: "Tension de cellule la plus basse")
        case .cellMaximum: LocalizedText(en: "Highest cell voltage", fr: "Tension de cellule la plus haute")
        case .cellAverage: LocalizedText(en: "Average cell voltage", fr: "Tension moyenne des cellules")
        case .cellDelta: LocalizedText(en: "Difference between cells", fr: "Écart entre les cellules")
        case .cellMinimumIndex: LocalizedText(en: "Lowest cell", fr: "Cellule la plus basse")
        case .cellMaximumIndex: LocalizedText(en: "Highest cell", fr: "Cellule la plus haute")
        case .cellSum: LocalizedText(en: "Sum of the cell voltages", fr: "Somme des tensions des cellules")
        case .cellCount: LocalizedText(en: "Cells read", fr: "Cellules lues")
        }
    }

    public var unit: String? {
        switch self {
        case .power: "kW"
        case .cellMinimum, .cellMaximum, .cellAverage, .cellDelta, .cellSum: "V"
        case .cellMinimumIndex, .cellMaximumIndex, .cellCount: nil
        }
    }

    public var decimals: Int {
        switch self {
        case .power, .cellSum: 1
        case .cellMinimum, .cellMaximum, .cellAverage, .cellDelta: 3
        case .cellMinimumIndex, .cellMaximumIndex, .cellCount: 0
        }
    }

    /// The signals it is calculated from.
    public var inputs: [String] {
        self == .power ? [KnownSignal.voltage, KnownSignal.current] : [KnownSignal.cell]
    }
}

public enum DerivedValues {
    static func isInput(_ signalId: String) -> Bool {
        signalId == KnownSignal.voltage || signalId == KnownSignal.current || signalId.hasPrefix(KnownSignal.cell + ".")
    }

    /// Calculates what the current readings allow. Nothing is given for a value whose inputs are
    /// not all current.
    /// - Parameter cells: how many cells the battery has.
    public static func calculate(from readings: [String: Reading], cells: Int, at now: Date) -> [Reading] {
        func fresh(_ id: String) -> (value: Double, reading: Reading)? {
            guard let reading = readings[id], reading.isFresh(at: now), let value = reading.value else { return nil }
            return (value, reading)
        }
        var results: [Reading] = []

        if let voltage = fresh(KnownSignal.voltage), let current = fresh(KnownSignal.current) {
            let power = -voltage.value * current.value / 1000
            results.append(reading(.power, power, from: [voltage.reading, current.reading]))
        }

        let found = (1...max(1, cells)).compactMap { index in
            fresh("\(KnownSignal.cell).\(index)").map { (index: index, value: $0.value, reading: $0.reading) }
        }
        guard !found.isEmpty else { return results }
        let inputs = found.map(\.reading)
        results.append(reading(.cellCount, Double(found.count), from: inputs))

        // A minimum among a part of the cells would look like the real one.
        guard found.count == cells,
              let lowest = found.min(by: { $0.value < $1.value }),
              let highest = found.max(by: { $0.value < $1.value }) else { return results }
        let sum = found.reduce(0) { $0 + $1.value }
        results += [
            reading(.cellMinimum, lowest.value, from: inputs),
            reading(.cellMaximum, highest.value, from: inputs),
            reading(.cellAverage, sum / Double(cells), from: inputs),
            reading(.cellDelta, highest.value - lowest.value, from: inputs),
            reading(.cellMinimumIndex, Double(lowest.index), from: inputs),
            reading(.cellMaximumIndex, Double(highest.index), from: inputs),
            reading(.cellSum, sum, from: inputs),
        ]
        return results
    }

    /// As old as its oldest input, and current only as long as all of them are.
    private static func reading(_ signal: DerivedSignal, _ value: Double, from inputs: [Reading]) -> Reading {
        let date = inputs.map(\.date).min() ?? .distantPast
        let end = inputs.map { $0.date.addingTimeInterval($0.lifetime) }.min() ?? date
        return Reading(
            signalId: signal.id, value: value, text: nil, raw: [], date: date,
            status: .valid, lifetime: end.timeIntervalSince(date)
        )
    }
}
