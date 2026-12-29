/// The request that asks a computer who it is.
public struct IdentificationDefinition: Hashable, Sendable {
    public struct Field: Hashable, Decodable, Sendable {
        public enum Format: String, Codable, Sendable {
            case ascii, hex
        }

        /// `partNumber`, `supplier`, `hardware`, `software`, `version`, `calibration`.
        public let id: String
        public let offset: Int
        public let length: Int
        public let format: Format
    }

    public let send: [UInt8]
    public let minimumLength: Int
    public let fields: [Field]
    public let sources: [String]

    /// The readable fields of an answer, by id. Empty when the answer is too short.
    public func decode(_ data: [UInt8]) -> [String: String] {
        guard data.count >= minimumLength else { return [:] }
        return fields.reduce(into: [:]) { result, field in
            let bytes = data[field.offset..<field.offset + field.length]
            switch field.format {
            case .ascii: result[field.id] = SignalDecoder.printableText(bytes)
            case .hex: result[field.id] = Hex.string(bytes)
            }
        }
    }
}

extension IdentificationDefinition: Decodable {
    private enum Key: String, CodingKey {
        case send, minimumLength, fields, sources
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        send = try values.hexBytes(forKey: .send)
        minimumLength = try values.decode(Int.self, forKey: .minimumLength)
        fields = try values.decode([Field].self, forKey: .fields)
        sources = try values.decode([String].self, forKey: .sources)
    }
}
