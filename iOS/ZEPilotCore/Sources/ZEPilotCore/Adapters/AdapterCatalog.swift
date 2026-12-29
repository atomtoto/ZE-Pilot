import Foundation

/// The adapters the app knows, read from `Protocol/data/adapters.json`.
public struct AdapterCatalog: Sendable {
    /// Where a Bluetooth adapter hides its serial port.
    public struct BleProfile: Hashable, Identifiable, Decodable, Sendable {
        public enum Evidence: String, Decodable, Sendable {
            /// The maker's document, a real device, or only a constant in another app.
            case vendor, device, code
        }

        public let id: String
        public let name: String
        public let service: BluetoothUUID
        /// Nil when only the service is known.
        public let notify: BluetoothUUID?
        public let write: BluetoothUUID?
        public let evidence: Evidence
        public let sources: [String]
    }

    /// An address to offer for Wi-Fi adapters.
    public struct WifiPreset: Hashable, Identifiable, Sendable {
        public let id: String
        public let name: String
        public let host: String
        public let port: Int
        /// How the names of its networks start.
        public let networks: [String]
        public let note: LocalizedText?
        public let sources: [String]
    }

    public let ble: [BleProfile]
    public let names: AdapterNames
    public let wifi: [WifiPreset]
    /// Standard services that never carry the serial port.
    public let skippedServices: Set<BluetoothUUID>

    public static func decode(_ data: Data) throws(DefinitionError) -> AdapterCatalog {
        let file = try DefinitionError.decoding(CatalogFile.self, from: data)
        guard file.schema == 1 else { throw DefinitionError("schema \(file.schema) is not supported") }
        let sources = Set(file.sources.map(\.id))
        let references = file.ble.flatMap(\.sources) + file.wifi.flatMap(\.sources) + file.names.flatMap(\.sources)
        if let unknown = references.first(where: { !sources.contains($0) }) {
            throw DefinitionError("unknown source \(unknown)")
        }
        for preset in file.wifi where !(1...65535).contains(preset.port) {
            throw DefinitionError("wifi \(preset.id): port \(preset.port) does not exist")
        }
        return AdapterCatalog(
            ble: file.ble, names: AdapterNames(entries: file.names), wifi: file.wifi,
            skippedServices: Set(file.skippedServices)
        )
    }
}

/// Recognises an adapter by the name it advertises.
public struct AdapterNames: Sendable {
    struct Entry: Decodable {
        let contains: String
        let name: String
        let sources: [String]
    }

    let entries: [Entry]

    /// The brand to show, or nil when the name says nothing. The first entry that fits wins.
    public func match(_ advertisedName: String) -> String? {
        let advertisedName = advertisedName.lowercased()
        return entries.first { advertisedName.contains($0.contains.lowercased()) }?.name
    }
}

extension AdapterCatalog.WifiPreset: Decodable {
    private enum Key: String, CodingKey {
        case id, name, host, port, networks, note, sources
    }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: Key.self)
        id = try values.decode(String.self, forKey: .id)
        name = try values.decode(String.self, forKey: .name)
        host = try values.decode(String.self, forKey: .host)
        port = try values.decode(Int.self, forKey: .port)
        networks = try values.decodeIfPresent([String].self, forKey: .networks) ?? []
        note = try values.decodeIfPresent(LocalizedText.self, forKey: .note)
        sources = try values.decode([String].self, forKey: .sources)
    }
}

private struct CatalogFile: Decodable {
    struct Source: Decodable {
        let id: String
    }

    let schema: Int
    let sources: [Source]
    let ble: [AdapterCatalog.BleProfile]
    let names: [AdapterNames.Entry]
    let wifi: [AdapterCatalog.WifiPreset]
    let skippedServices: [BluetoothUUID]
}
