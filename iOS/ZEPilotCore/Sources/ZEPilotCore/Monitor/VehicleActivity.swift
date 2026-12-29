import Foundation

/// What the van is doing, as far as its current values tell.
public enum VehicleActivity: String, CaseIterable, Sendable {
    case charging, driving
    /// Ignition on, not moving.
    case ready
    case parked
    case unknown

    public init(readings: [String: Reading], at now: Date) {
        let mode = readings.freshValue(KnownSignal.chargeMode, at: now)
        let status = readings.freshValue(KnownSignal.chargeStatus, at: now)
        let speed = readings.freshValue(KnownSignal.speed, at: now)
        let key = readings.freshValue(KnownSignal.key, at: now)
        if mode == 1 || mode == 3 || status == 3 {
            self = .charging
        } else if let speed, speed > 0 {
            self = .driving
        } else if key == 0 {
            self = .parked
        } else if key == 1, speed == 0 {
            self = .ready
        } else {
            self = .unknown
        }
    }
}
