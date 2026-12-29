/// One computer of the van.
public struct EcuDefinition: Hashable, Identifiable, Sendable {
    public let id: String
    public let name: LocalizedText
    /// CAN id of the requests.
    public let tx: UInt32
    /// CAN id of its answers.
    public let rx: UInt32
    /// Whether it answers the identification request.
    public let hasIdentification: Bool
    public let faults: FaultsDefinition?
    /// The known versions of this computer, when their replies differ.
    public let layouts: [LayoutDefinition]

    /// How to read the faults, given the layout found: some layouts have their own way.
    public func faults(layout layoutId: String?) -> FaultsDefinition? {
        layouts.first { $0.id == layoutId }?.faults ?? faults
    }
}

/// One version of a computer, recognised by what it answers and never by the van's version.
public struct LayoutDefinition: Hashable, Identifiable, Sendable {
    public struct Probe: Hashable, Sendable {
        public let send: [UInt8]
        public let minimumLength: Int
        public let maximumLength: Int?
        public let offset: Int
        /// Text expected at `offset`, or empty when the length is enough.
        public let ascii: [UInt8]

        func matches(_ data: [UInt8]) -> Bool {
            guard data.count >= minimumLength, data.count <= maximumLength ?? .max else { return false }
            return data.dropFirst(offset).starts(with: ascii)
        }
    }

    public let id: String
    public let name: LocalizedText
    public let probes: [Probe]
    public let faults: FaultsDefinition?
}

public enum FaultFormat: String, Codable, Sendable {
    /// ISO 14229: `19 02`.
    case uds
    /// ISO 14230: `17`.
    case kwp
}

/// What a computer remembers about one fault, besides the code.
public enum FaultDetailKind: String, Codable, CaseIterable, Sendable {
    case distance, cyclesSince, occurrences, lastSeenAt, distancePresent, firstSeenAt
}

/// How to read the faults of a computer, and to clear them when that is known.
public struct FaultsDefinition: Hashable, Sendable {
    public struct Detail: Hashable, Sendable {
        public let record: UInt8
        public let kind: FaultDetailKind
        public let length: Int
    }

    public struct Query: Hashable, Sendable {
        public let send: [UInt8]
        public let format: FaultFormat
    }

    public let query: Query
    /// Asked when the first one is refused or gets no answer.
    public let fallback: Query?
    public let clear: [UInt8]?
    public let details: [Detail]
}

extension EcuDefinition: Decodable {
    private enum Key: String, CodingKey {
        case id, name, tx, rx, identification, faults, layouts
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        id = try values.decode(String.self, forKey: .id)
        name = try values.decode(LocalizedText.self, forKey: .name)
        tx = try values.hexNumber(forKey: .tx)
        rx = try values.hexNumber(forKey: .rx)
        hasIdentification = try values.decode(Bool.self, forKey: .identification)
        faults = try values.decodeIfPresent(FaultsDefinition.self, forKey: .faults)
        layouts = try values.decodeIfPresent([LayoutDefinition].self, forKey: .layouts) ?? []
    }
}

extension LayoutDefinition: Decodable {}

extension LayoutDefinition.Probe: Decodable {
    private enum Key: String, CodingKey {
        case send, minimumLength, maximumLength, offset, ascii
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        send = try values.hexBytes(forKey: .send)
        minimumLength = try values.decode(Int.self, forKey: .minimumLength)
        maximumLength = try values.decodeIfPresent(Int.self, forKey: .maximumLength)
        offset = try values.decodeIfPresent(Int.self, forKey: .offset) ?? 0
        ascii = Array((try values.decodeIfPresent(String.self, forKey: .ascii) ?? "").utf8)
    }
}

extension FaultsDefinition: Decodable {
    private enum Key: String, CodingKey {
        case send, format, clear, details, fallback
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        query = try Query(from: decoder)
        fallback = try values.decodeIfPresent(Query.self, forKey: .fallback)
        clear = try values.hexBytesIfPresent(forKey: .clear)
        details = try values.decodeIfPresent([Detail].self, forKey: .details) ?? []
    }
}

extension FaultsDefinition.Query: Decodable {
    private enum Key: String, CodingKey {
        case send, format
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        send = try values.hexBytes(forKey: .send)
        format = try values.decode(FaultFormat.self, forKey: .format)
    }
}

extension FaultsDefinition.Detail: Decodable {
    private enum Key: String, CodingKey {
        case record, kind, length
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        record = try values.hexNumber(forKey: .record)
        kind = try values.decode(FaultDetailKind.self, forKey: .kind)
        length = try values.decode(Int.self, forKey: .length)
    }
}
