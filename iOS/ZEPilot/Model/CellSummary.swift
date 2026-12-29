import Foundation
import ZEPilotCore

/// The cells of the battery with a current voltage, and how they compare.
struct CellSummary: Equatable {
    struct Cell: Equatable, Identifiable {
        let number: Int
        /// V, nil when there is no current voltage.
        let voltage: Double?

        var id: Int { number }
    }

    let cells: [Cell]
    /// The engine only gives these when every cell is current: a minimum among some would mislead.
    let average: Double?
    let lowest: Int?
    let highest: Int?

    init(count: Int, voltage: (Int) -> Double?, average: Double?, lowest: Double?, highest: Double?) {
        cells = (1...max(1, count)).map { Cell(number: $0, voltage: voltage($0)) }
        self.average = average
        self.lowest = lowest.map { Int($0) }
        self.highest = highest.map { Int($0) }
    }

    init(values: ValueBoard, count: Int) {
        self.init(
            count: count, voltage: { values["\(SignalID.cell).\($0)"].value },
            average: values[DerivedSignal.cellAverage.id].value,
            lowest: values[DerivedSignal.cellMinimumIndex.id].value,
            highest: values[DerivedSignal.cellMaximumIndex.id].value
        )
    }

    var readCount: Int { cells.count { $0.voltage != nil } }

    /// Volts above or below the average.
    func deviation(of cell: Cell) -> Double? {
        guard let voltage = cell.voltage, let average else { return nil }
        return voltage - average
    }

    /// The end of the color scale. Never under 10 mV: on a healthy battery, the noise of the
    /// measurement must not look like a fault.
    var scale: Double {
        max(0.01, cells.compactMap(deviation).map(abs).max() ?? 0)
    }
}
