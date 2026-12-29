/// The published names of the fault codes.
public struct FaultCatalog: Hashable, Sendable {
    public struct Name: Hashable, Sendable {
        public let title: LocalizedText
        public let highVoltage: Bool
    }

    struct Entry: Hashable, Sendable {
        let ecuId: String
        let layoutId: String?
        let codes: ClosedRange<UInt16>
        /// Number of the first code of a range, written in place of `{n}`.
        let firstNumber: Int
        let title: LocalizedText
        let highVoltage: Bool
    }

    let entries: [Entry]
    let failureTypes: [UInt8: LocalizedText]

    /// Nil when this computer's name for the code is not published. The same code means something
    /// else in another computer, so its name is never borrowed.
    public func name(ecu ecuId: String, layout layoutId: String?, code: UInt16) -> Name? {
        entries.first { entry in
            entry.ecuId == ecuId && entry.codes.contains(code) && (entry.layoutId == nil || entry.layoutId == layoutId)
        }.map { entry in
            let number = Int(code - entry.codes.lowerBound) + entry.firstNumber
            return Name(title: entry.title.replacing("{n}", with: String(number)), highVoltage: entry.highVoltage)
        }
    }

    /// What kind of failure the last byte of a fault code stands for.
    public func failure(_ type: UInt8) -> LocalizedText? {
        failureTypes[type]
    }
}

extension FaultCatalog.Entry: Decodable {
    private enum Key: String, CodingKey {
        case ecu, layout, code, from, to, firstNumber, name, highVoltage
    }

    init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        ecuId = try values.decode(String.self, forKey: .ecu)
        layoutId = try values.decodeIfPresent(String.self, forKey: .layout)
        title = try values.decode(LocalizedText.self, forKey: .name)
        highVoltage = try values.decodeIfPresent(Bool.self, forKey: .highVoltage) ?? false
        if values.contains(.code) {
            let code = try values.hexNumber(UInt16.self, forKey: .code)
            codes = code...code
            firstNumber = 1
        } else {
            let first = try values.hexNumber(UInt16.self, forKey: .from)
            let last = try values.hexNumber(UInt16.self, forKey: .to)
            guard first <= last else {
                throw DecodingError.dataCorruptedError(forKey: .to, in: values, debugDescription: "the range ends before it starts")
            }
            codes = first...last
            firstNumber = try values.decode(Int.self, forKey: .firstNumber)
        }
    }
}
