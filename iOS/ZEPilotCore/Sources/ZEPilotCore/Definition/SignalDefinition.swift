/// The screens group values by category.
public enum SignalCategory: String, Codable, CaseIterable, Sendable {
    case battery, driving, motor, charging, climate, lowVoltage, history, body, identity
}

public enum SignalKind: String, Codable, Sendable {
    case number, state, text
}

/// One value inside a reply: where its bits are, and what they mean.
public struct SignalDefinition: Hashable, Identifiable, Sendable {
    /// Several values of the same nature in one reply, such as the cell voltages.
    public struct Array: Hashable, Sendable {
        public let count: Int
        /// Bytes from one element to the next.
        public let stride: Int
        public let firstIndex: Int
    }

    public let id: String
    public let name: LocalizedText
    public let category: SignalCategory
    public let unit: String?
    public let kind: SignalKind
    /// Digits worth showing after the decimal separator.
    public let decimals: Int
    /// First byte, counted after the echo of the request.
    public let offset: Int
    public let length: Int
    /// First bit, counted from the most significant bit of the signal's bytes.
    public let bitOffset: Int
    public let bitLength: Int
    public let isSigned: Bool
    public let scale: Double
    public let add: Double
    /// Raw values that mean "not available".
    public let invalidRaw: [UInt32]
    public let minimum: Double?
    public let maximum: Double?
    public let states: [UInt32: LocalizedText]
    public let array: Array?
    public let evidence: [VehicleVariant: EvidenceLevel]
    public let sources: [String]
    public let note: LocalizedText?
    public let help: LocalizedText?

    /// Nil when nothing is known about this value on that van.
    public func evidence(for variant: VehicleVariant) -> EvidenceLevel? {
        evidence[variant]
    }

    /// The ids of the readings this signal gives: its own, or one per element.
    public var readingIds: [String] {
        guard let array else { return [id] }
        return (0..<array.count).map { "\(id).\(array.firstIndex + $0)" }
    }

    /// The meaning of a state.
    public func stateName(_ value: Double) -> LocalizedText? {
        UInt32(exactly: value).flatMap { states[$0] }
    }

    /// Number of reply bytes needed to read every element.
    var endOffset: Int {
        offset + (array.map { ($0.count - 1) * $0.stride } ?? 0) + length
    }
}

extension SignalDefinition: Decodable {
    private enum Key: String, CodingKey {
        case id, name, category, unit, kind, decimals, offset, length, bitOffset, bitLength, signed, scale, add
        case invalidRaw, min, max, states, count, stride, firstIndex, evidence, sources, note, help
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        id = try values.decode(String.self, forKey: .id)
        name = try values.decode(LocalizedText.self, forKey: .name)
        category = try values.decode(SignalCategory.self, forKey: .category)
        unit = try values.decodeIfPresent(String.self, forKey: .unit)
        kind = try values.decodeIfPresent(SignalKind.self, forKey: .kind) ?? .number
        decimals = try values.decodeIfPresent(Int.self, forKey: .decimals) ?? 0
        offset = try values.decode(Int.self, forKey: .offset)
        length = try values.decode(Int.self, forKey: .length)
        bitOffset = try values.decodeIfPresent(Int.self, forKey: .bitOffset) ?? 0
        bitLength = try values.decodeIfPresent(Int.self, forKey: .bitLength) ?? length * 8 - bitOffset
        isSigned = try values.decodeIfPresent(Bool.self, forKey: .signed) ?? false
        scale = try values.decodeIfPresent(Double.self, forKey: .scale) ?? 1
        add = try values.decodeIfPresent(Double.self, forKey: .add) ?? 0
        invalidRaw = try values.decodeIfPresent([UInt32].self, forKey: .invalidRaw) ?? []
        minimum = try values.decodeIfPresent(Double.self, forKey: .min)
        maximum = try values.decodeIfPresent(Double.self, forKey: .max)
        sources = try values.decode([String].self, forKey: .sources)
        note = try values.decodeIfPresent(LocalizedText.self, forKey: .note)
        help = try values.decodeIfPresent(LocalizedText.self, forKey: .help)

        let names = try values.decodeIfPresent([String: LocalizedText].self, forKey: .states) ?? [:]
        states = try names.reduce(into: [:]) { states, entry in
            guard let raw = UInt32(entry.key) else {
                throw DecodingError.dataCorruptedError(forKey: .states, in: values, debugDescription: "\"\(entry.key)\" is not a number")
            }
            states[raw] = entry.value
        }

        let levels = try values.decode([String: EvidenceLevel].self, forKey: .evidence)
        evidence = try levels.reduce(into: [:]) { evidence, entry in
            guard let variant = VehicleVariant(rawValue: entry.key) else {
                throw DecodingError.dataCorruptedError(forKey: .evidence, in: values, debugDescription: "unknown variant \"\(entry.key)\"")
            }
            evidence[variant] = entry.value
        }

        if values.contains(.count) || values.contains(.stride) || values.contains(.firstIndex) {
            array = Array(
                count: try values.decode(Int.self, forKey: .count),
                stride: try values.decode(Int.self, forKey: .stride),
                firstIndex: try values.decode(Int.self, forKey: .firstIndex)
            )
        } else {
            array = nil
        }
    }
}
