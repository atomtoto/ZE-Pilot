/// Hexadecimal text, as adapters and the vehicle definition write it.
public enum Hex {
    /// The bytes of a strict hex string: an even number of digits, nothing else.
    public static func bytes(_ text: some StringProtocol) -> [UInt8]? {
        let digits = text.utf8.map(nibble)
        guard digits.count.isMultiple(of: 2), !digits.contains(nil) else { return nil }
        let values = digits.compactMap(\.self)
        return stride(from: 0, to: values.count, by: 2).map { values[$0] << 4 | values[$0 + 1] }
    }

    /// Upper case, without spaces.
    public static func string(_ bytes: some Sequence<UInt8>) -> String {
        bytes.map { byte in
            let text = String(byte, radix: 16, uppercase: true)
            return byte < 0x10 ? "0" + text : text
        }.joined()
    }

    /// A number of 1 to 8 digits, such as a CAN id.
    static func number(_ text: some StringProtocol) -> UInt32? {
        guard (1...8).contains(text.utf8.count), isHex(text) else { return nil }
        return UInt32(text, radix: 16)
    }

    static func isHex(_ text: some StringProtocol) -> Bool {
        text.utf8.allSatisfy { nibble($0) != nil }
    }

    /// A CAN id the way AT commands expect it: 3 digits, or 8 for a 29-bit id.
    static func canId(_ id: UInt32) -> String {
        let text = String(id, radix: 16, uppercase: true)
        let width = id > 0x7FF ? 8 : 3
        return String(repeating: "0", count: max(0, width - text.count)) + text
    }

    private static func nibble(_ character: UInt8) -> UInt8? {
        switch character {
        case UInt8(ascii: "0")...UInt8(ascii: "9"): character - UInt8(ascii: "0")
        case UInt8(ascii: "A")...UInt8(ascii: "F"): character - UInt8(ascii: "A") + 10
        case UInt8(ascii: "a")...UInt8(ascii: "f"): character - UInt8(ascii: "a") + 10
        default: nil
        }
    }
}
