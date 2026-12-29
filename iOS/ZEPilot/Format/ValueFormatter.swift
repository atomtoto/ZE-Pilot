import Foundation
import ZEPilotCore

/// The units the owner chose.
struct UnitPreferences: Hashable {
    var distance = DistanceUnit.kilometres
    var temperature = TemperatureUnit.celsius
}

/// A number ready to show, apart from its unit so that a screen can make the unit smaller.
struct FormattedValue: Hashable {
    let number: String
    let unit: String?
    /// No space before a percent sign in English.
    var separator = "\u{A0}"

    var text: String { unit.map { number + separator + $0 } ?? number }
}

/// Writes the values of the van in the units of the owner and in the language of the app.
struct ValueFormatter: Hashable {
    /// Shown when there is no current value.
    static let nothing = "—"
    private static let milesPerKilometre = 0.621371192

    var units = UnitPreferences()
    var language = AppLanguage.current
    var locale = Locale.current

    // MARK: Values of the van

    /// A current value of any kind as one text.
    func text(_ value: Double?, _ text: String? = nil, of signal: SignalInfo) -> String {
        if let text { return text }
        return value.map { format($0, of: signal).text } ?? Self.nothing
    }

    func format(_ value: Double, of signal: SignalInfo) -> FormattedValue {
        if signal.kind == .state {
            return FormattedValue(number: signal.stateName(value) ?? number(value, decimals: 0), unit: nil)
        }
        return format(value, unit: signal.unit, decimals: signal.decimals)
    }

    /// - Parameter unit: as written in the definition.
    func format(_ value: Double, unit: String?, decimals: Int) -> FormattedValue {
        switch unit {
        case "min": return FormattedValue(number: duration(minutes: value), unit: nil)
        case "months": return FormattedValue(number: String(localized: "\(Int(value.rounded())) months"), unit: nil)
        case "%":
            return FormattedValue(
                number: number(value, decimals: decimals), unit: "%", separator: language == .fr ? "\u{A0}" : ""
            )
        default:
            let (value, unit) = convert(value, unit: unit)
            return FormattedValue(number: number(value, decimals: decimals), unit: unit)
        }
    }

    /// The value and the unit the owner reads, which are also those of the charts.
    func convert(_ value: Double, unit: String?) -> (value: Double, unit: String?) {
        let usesMiles = units.distance == .miles
        return switch unit {
        case "km" where usesMiles: (value * Self.milesPerKilometre, "mi")
        case "km/h" where usesMiles: (value * Self.milesPerKilometre, "mph")
        case "kWh/100 km" where usesMiles: (value / Self.milesPerKilometre, "kWh/100\u{A0}mi")
        case "kWh/100 km": (value, "kWh/100\u{A0}km")
        case "°C" where units.temperature == .fahrenheit: (value * 9 / 5 + 32, "°F")
        case "rpm" where language == .fr: (value, "tr/min")
        default: (value, unit)
        }
    }

    /// What a computer keeps with a fault: its distances are in kilometres.
    func text(_ value: Int, of kind: FaultDetailKind) -> String {
        switch kind {
        case .distance, .firstSeenAt, .lastSeenAt, .distancePresent: format(Double(value), unit: "km", decimals: 0).text
        case .occurrences, .cyclesSince: number(Double(value), decimals: 0)
        }
    }

    // MARK: Pieces

    func number(_ value: Double, decimals: Int, signed: Bool = false) -> String {
        // Without this, −0.04 with one decimal would read "−0.0".
        let scale = pow(10, Double(decimals))
        let rounded = (value * scale).rounded() / scale
        return (rounded == 0 ? 0 : rounded).formatted(
            .number.precision(.fractionLength(decimals)).sign(strategy: signed ? .always(includingZero: false) : .automatic).locale(locale)
        )
    }

    /// `2 h 05 min`, or `45 min` under an hour.
    func duration(minutes: Double) -> String {
        let minutes = Int(minutes.rounded())
        return minutes < 60
            ? String(localized: "\(minutes) min")
            : String(localized: "\(minutes / 60) h \(minutes % 60) min")
    }

    /// `12:05` or `1:12:05`, for a recording.
    func clock(seconds: TimeInterval) -> String {
        Duration.seconds(seconds.rounded(.down)).formatted(
            seconds < 3600 ? .time(pattern: .minuteSecond) : .time(pattern: .hourMinuteSecond)
        )
    }
}

extension ValueFormatter {
    /// `3.944 – 3.960 V`, or a single value when both ends read the same.
    func range(_ lowest: Double, _ highest: Double, of signal: SignalInfo) -> String {
        let low = format(lowest, of: signal), high = format(highest, of: signal)
        return low == high || low.unit == nil ? (low == high ? low.text : "\(low.text) – \(high.text)") : "\(low.number) – \(high.text)"
    }
}
