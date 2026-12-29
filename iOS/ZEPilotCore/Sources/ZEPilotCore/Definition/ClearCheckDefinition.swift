/// A condition the van must meet before its fault codes may be cleared.
public struct ClearCheckDefinition: Hashable, Sendable {
    public let signalId: String
    public let accepted: [Double]
}

extension ClearCheckDefinition: Decodable {
    private enum Key: String, CodingKey {
        case signal, equals, oneOf
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        signalId = try values.decode(String.self, forKey: .signal)
        accepted = values.contains(.equals)
            ? [try values.decode(Double.self, forKey: .equals)]
            : try values.decode([Double].self, forKey: .oneOf)
    }
}
