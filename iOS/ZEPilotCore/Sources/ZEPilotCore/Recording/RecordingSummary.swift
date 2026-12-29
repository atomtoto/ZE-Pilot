import Foundation

/// What a recording comes down to. A value the van never gave is nil.
public struct RecordingSummary: Hashable, Codable, Sendable {
    /// Seconds.
    public let duration: TimeInterval
    /// %.
    public let startSoc: Double?
    public let endSoc: Double?
    /// Kilometres, calculated from the speed.
    public let distance: Double?
    /// kWh taken from the battery.
    public let energyUsed: Double?
    /// kWh put back by braking or charging.
    public let energyRecovered: Double?
    /// kW.
    public let maxPower: Double?
    public let minPower: Double?
    /// km/h.
    public let maxSpeed: Double?
    /// °C.
    public let minBatteryTemperature: Double?
    public let maxBatteryTemperature: Double?

    public init(_ recording: Recording) {
        let soc = recording.series(KnownSignal.soc)
        let speed = recording.series(KnownSignal.speed)
        let power = recording.series(DerivedSignal.power.id)
        let temperature = recording.series(KnownSignal.batteryTemperature).map(\.value)
        duration = recording.rows.last?.elapsed ?? 0
        startSoc = soc.first?.value
        endSoc = soc.last?.value
        distance = Integral(of: speed).map { $0.positive / 3600 }
        let energy = Integral(of: power)
        energyUsed = energy.map { $0.positive / 3600 }
        energyRecovered = energy.map { $0.negative / 3600 }
        maxPower = power.map(\.value).max()
        minPower = power.map(\.value).min()
        maxSpeed = speed.map(\.value).max()
        minBatteryTemperature = temperature.min()
        maxBatteryTemperature = temperature.max()
    }
}

/// The areas above and below zero of a series, by trapezoids.
private struct Integral {
    /// Over a longer gap nothing is known: joining its ends would invent values.
    private static let longestGap: TimeInterval = 5

    private(set) var positive = 0.0
    /// Counted as a positive number.
    private(set) var negative = 0.0

    /// Nil when there is nothing to integrate: "not known" is not zero.
    init?(of series: [(elapsed: TimeInterval, value: Double)]) {
        var isEmpty = true
        for (start, end) in zip(series, series.dropFirst()) {
            let time = end.elapsed - start.elapsed
            guard time > 0, time <= Self.longestGap else { continue }
            isEmpty = false
            if start.value * end.value < 0 {
                // The line crosses zero: one triangle on each side.
                let crossing = time * start.value / (start.value - end.value)
                add(start.value * crossing / 2)
                add(end.value * (time - crossing) / 2)
            } else {
                add((start.value + end.value) / 2 * time)
            }
        }
        if isEmpty { return nil }
    }

    private mutating func add(_ area: Double) {
        if area > 0 { positive += area } else { negative -= area }
    }
}
