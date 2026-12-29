import Foundation

/// The energy put into the battery since the connection, calculated from its power.
struct ChargeMeter: Equatable {
    /// Over a longer gap nothing is known: joining its ends would invent energy.
    private static let longestGap: TimeInterval = 5

    /// kWh, nil until two readings follow each other during a charge.
    private(set) var energy: Double?
    private var last: Sample?

    private struct Sample: Equatable {
        let date: Date
        /// kW going into the battery.
        let power: Double
    }

    /// - Parameter power: kW taken from the battery, negative while it charges.
    mutating func add(power: Double, at date: Date, isCharging: Bool) {
        guard isCharging else {
            last = nil
            return
        }
        let sample = Sample(date: date, power: max(0, -power))
        if let last {
            let time = date.timeIntervalSince(last.date)
            guard time > 0 else { return }
            if time <= Self.longestGap { energy = (energy ?? 0) + (last.power + sample.power) / 2 * time / 3600 }
        }
        last = sample
    }
}
