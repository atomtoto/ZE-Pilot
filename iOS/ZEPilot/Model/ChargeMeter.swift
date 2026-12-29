import Foundation
import ZEPilotCore

/// The energy put into the battery since the connection, calculated from its power.
struct ChargeMeter {
    /// kWh, nil until two readings follow each other during a charge.
    private(set) var energy: Double?
    private var last: Sample?

    private struct Sample {
        let date: Date
        /// Over a longer gap than a reading stays current nothing is known: joining its ends would
        /// invent energy.
        let end: Date
        /// kW going into the battery.
        let power: Double
    }

    /// - Parameter reading: the calculated power, negative while the battery charges.
    mutating func add(_ reading: Reading, at now: Date, isCharging: Bool) {
        guard isCharging, reading.isFresh(at: now), let power = reading.value else {
            last = nil
            return
        }
        let sample = Sample(date: now, end: now.addingTimeInterval(reading.lifetime), power: max(0, -power))
        if let last, now > last.date, now <= last.end {
            energy = (energy ?? 0) + (last.power + sample.power) / 2 * now.timeIntervalSince(last.date) / 3600
        }
        last = sample
    }
}
