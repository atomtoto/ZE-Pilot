/// What a Bluetooth device offers, as the app discovered it.
public struct DiscoveredService: Hashable, Sendable {
    public struct Characteristic: Hashable, Sendable {
        public enum Property: String, Hashable, Codable, Sendable {
            case read, write, writeWithoutResponse, notify, indicate
        }

        public let uuid: BluetoothUUID
        public let properties: Set<Property>

        public init(uuid: BluetoothUUID, properties: Set<Property>) {
            self.uuid = uuid
            self.properties = properties
        }

        var canNotify: Bool { !properties.isDisjoint(with: [.notify, .indicate]) }
        var canWrite: Bool { !properties.isDisjoint(with: [.write, .writeWithoutResponse]) }
    }

    public let uuid: BluetoothUUID
    public let characteristics: [Characteristic]

    public init(uuid: BluetoothUUID, characteristics: [Characteristic]) {
        self.uuid = uuid
        self.characteristics = characteristics
    }
}

/// A pair of characteristics that may be the serial port of an adapter.
public struct GattCandidate: Hashable, Sendable {
    public enum WriteType: String, Hashable, Sendable {
        case withResponse, withoutResponse
    }

    public let service: BluetoothUUID
    public let notify: BluetoothUUID
    public let write: BluetoothUUID
    public let writeType: WriteType
}

/// Lists the serial ports a device may have, the most likely first. The app keeps the first that
/// answers `ATI`.
public struct BleProfileMatcher: Sendable {
    private let catalog: AdapterCatalog

    public init(catalog: AdapterCatalog) {
        self.catalog = catalog
    }

    public func candidates(services: [DiscoveredService]) -> [GattCandidate] {
        let known = catalog.ble.flatMap { profile in
            services.filter { $0.uuid == profile.service }.compactMap { candidate(in: $0, profile: profile) }
        }
        let knownServices = Set(catalog.ble.map(\.service))
        let others = services
            .filter { !knownServices.contains($0.uuid) && !catalog.skippedServices.contains($0.uuid) }
            .compactMap { candidate(in: $0, profile: nil) }
        return known + others
    }

    /// The listed characteristics when they can do their part. Some copies swap the two: what a
    /// characteristic can do counts more than the list.
    private func candidate(in service: DiscoveredService, profile: AdapterCatalog.BleProfile?) -> GattCandidate? {
        let notifying = service.characteristics.filter(\.canNotify)
        let writable = service.characteristics.filter(\.canWrite)
        guard let notify = notifying.first(where: { $0.uuid == profile?.notify }) ?? notifying.first,
              let write = writable.first(where: { $0.uuid == profile?.write }) ?? writable.first else { return nil }
        return GattCandidate(
            service: service.uuid, notify: notify.uuid, write: write.uuid,
            writeType: write.properties.contains(.writeWithoutResponse) ? .withoutResponse : .withResponse
        )
    }
}
