import Foundation

/// When a value is worth asking for.
public enum Demand: String, Codable, Sendable {
    /// All the time.
    case always
    /// While a screen shows it.
    case visible
    /// Once after connecting, then rarely.
    case once
}

/// One question to one computer, and the values its answer holds.
public struct RequestDefinition: Hashable, Identifiable, Sendable {
    public let id: String
    public let ecuId: String
    public let send: [UInt8]
    /// Only for computers of this layout, or nil for all of them.
    public let layoutId: String?
    /// Bytes expected after the echo. A shorter or longer answer is another layout: it is not decoded.
    public let minimumLength: Int
    public let maximumLength: Int?
    public let period: TimeInterval
    public let demand: Demand
    public let signals: [SignalDefinition]

    func accepts(length: Int) -> Bool {
        length >= minimumLength && length <= maximumLength ?? .max
    }
}

/// A frame the van sends by itself. It is only listened to.
public struct BroadcastDefinition: Hashable, Identifiable, Sendable {
    public let id: String
    public let frame: UInt32
    public let minimumLength: Int
    public let period: TimeInterval
    public let demand: Demand
    public let signals: [SignalDefinition]
}

extension RequestDefinition: Decodable {
    private enum Key: String, CodingKey {
        case id, ecu, send, layout, minimumLength, maximumLength, period, demand, signals
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        id = try values.decode(String.self, forKey: .id)
        ecuId = try values.decode(String.self, forKey: .ecu)
        send = try values.hexBytes(forKey: .send)
        layoutId = try values.decodeIfPresent(String.self, forKey: .layout)
        minimumLength = try values.decode(Int.self, forKey: .minimumLength)
        maximumLength = try values.decodeIfPresent(Int.self, forKey: .maximumLength)
        period = try values.decode(TimeInterval.self, forKey: .period)
        demand = try values.decode(Demand.self, forKey: .demand)
        signals = try values.decode([SignalDefinition].self, forKey: .signals)
    }
}

extension BroadcastDefinition: Decodable {
    private enum Key: String, CodingKey {
        case id, frame, minimumLength, period, demand, signals
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        id = try values.decode(String.self, forKey: .id)
        frame = try values.hexNumber(forKey: .frame)
        minimumLength = try values.decode(Int.self, forKey: .minimumLength)
        period = try values.decode(TimeInterval.self, forKey: .period)
        demand = try values.decode(Demand.self, forKey: .demand)
        signals = try values.decode([SignalDefinition].self, forKey: .signals)
    }
}
