import Foundation
import ZEPilotCore

/// One of the last charges, as the van remembers it.
struct PastCharge: Identifiable, Equatable {
    /// Its place in the van's list, the highest being the newest.
    let id: Int
    /// %.
    let soc: Double?
    /// Raw states, named by the definition.
    let type: Double?
    let end: Double?
    /// Minutes.
    let duration: Double?
    /// °C.
    let temperature: Double?
    /// Kilometres since the charge before it.
    let distance: Double?

    /// The charges the van gave, newest first.
    static func list(values: ValueBoard, count: Int) -> [PastCharge] {
        func value(_ id: String, _ index: Int) -> Double? { values["\(id).\(index)"].value }
        return (1...max(1, count)).reversed().compactMap { index in
            let odometer = value(SignalID.ChargeLog.odometer, index)
            let previous = value(SignalID.ChargeLog.odometer, index - 1)
            let charge = PastCharge(
                id: index, soc: value(SignalID.ChargeLog.soc, index), type: value(SignalID.ChargeLog.type, index),
                end: value(SignalID.ChargeLog.end, index), duration: value(SignalID.ChargeLog.duration, index),
                temperature: value(SignalID.ChargeLog.temperature, index),
                // A counter that goes back tells nothing.
                distance: odometer.flatMap { odometer in previous.map { odometer - $0 } }.flatMap { $0 >= 0 ? $0 : nil }
            )
            // An empty place of the list has neither a charge nor a duration.
            return charge.soc == nil && charge.duration == nil ? nil : charge
        }
    }
}
