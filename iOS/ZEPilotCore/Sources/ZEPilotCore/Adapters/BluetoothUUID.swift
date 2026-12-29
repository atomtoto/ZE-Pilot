/// A Bluetooth identifier. The short form and the long one built on the Bluetooth base are the same.
public struct BluetoothUUID: Hashable, Sendable, CustomStringConvertible {
    private static let baseSuffix = "-0000-1000-8000-00805F9B34FB"

    /// 4 digits when there is a short form, else the long form. In upper case.
    public let description: String

    /// Accepts `18F0`, `000018F0` and `000018f0-0000-1000-8000-00805f9b34fb`, in any case.
    public init?(_ text: String) {
        var text = text.uppercased()
        if text.wholeMatch(of: /[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}/) != nil {
            if text.hasSuffix(Self.baseSuffix) { text = String(text.prefix(8)) }
        } else if text.wholeMatch(of: /[0-9A-F]{4}|[0-9A-F]{8}/) == nil {
            return nil
        }
        description = text.count == 8 && text.hasPrefix("0000") ? String(text.suffix(4)) : text
    }
}

extension BluetoothUUID: Decodable {
    public init(from decoder: any Decoder) throws {
        let container = try decoder.singleValueContainer()
        let text = try container.decode(String.self)
        guard let uuid = BluetoothUUID(text) else {
            throw DecodingError.dataCorruptedError(in: container, debugDescription: "\"\(text)\" is not a Bluetooth UUID")
        }
        self = uuid
    }
}
