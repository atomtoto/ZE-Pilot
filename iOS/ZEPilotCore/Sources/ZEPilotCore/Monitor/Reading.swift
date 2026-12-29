import Foundation

/// A value at one moment.
public struct Reading: Hashable, Sendable {
    public enum Status: String, Hashable, Sendable {
        case valid
        /// The van answered that it has no value, or gave one that makes no sense.
        case invalid
        /// The computer does not know this request.
        case unsupported
    }

    /// A signal id, an element such as `cell.12`, or the id of a `DerivedSignal`.
    public let signalId: String
    /// The number, or the raw state for a signal of kind `state`.
    public let value: Double?
    public let text: String?
    /// The bytes the value was read from.
    public let raw: [UInt8]
    public let date: Date
    public let status: Status
    /// How long the value may be shown as current.
    public let lifetime: TimeInterval

    /// Whether the value may be shown as current. If not, say that there is none: never show it as
    /// if it were new. A date in the future means that the clock was changed: the age is unknown.
    public func isFresh(at now: Date) -> Bool {
        guard status == .valid else { return false }
        let age = now.timeIntervalSince(date)
        return age >= -Self.clockMargin && age <= lifetime
    }

    private static let clockMargin: TimeInterval = 1

    static func lifetime(period: TimeInterval, rate: RefreshRate) -> TimeInterval {
        max(3 * period * rate.factor, 5)
    }
}

/// How often the values are asked for.
public enum RefreshRate: String, Codable, CaseIterable, Sendable {
    case normal, slow

    var factor: Double {
        switch self {
        case .normal: 1
        case .slow: 3
        }
    }
}

extension [String: Reading] {
    /// The value of a signal, only while it is current.
    public func freshValue(_ signalId: String, at now: Date) -> Double? {
        guard let reading = self[signalId], reading.isFresh(at: now) else { return nil }
        return reading.value
    }
}
