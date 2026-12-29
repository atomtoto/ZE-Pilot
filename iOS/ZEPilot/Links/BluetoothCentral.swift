import CoreBluetooth
import Foundation

/// The phone's Bluetooth: the scan and the connections share one manager. It is made the first time
/// it is needed, because that is when iOS asks for the permission.
@Observable final class BluetoothCentral: NSObject {
    enum Availability: Hashable {
        /// iOS has not told yet, or the permission is being asked.
        case unknown
        case ready, off, denied, missing

        init(_ state: CBManagerState) {
            self = switch state {
            case .poweredOn: .ready
            case .poweredOff: .off
            case .unauthorized: .denied
            case .unsupported: .missing
            case .unknown, .resetting: .unknown
            @unknown default: .unknown
            }
        }

        var problem: ConnectionProblem? {
            switch self {
            case .off: .bluetoothOff
            case .denied: .bluetoothDenied
            case .missing: .bluetoothMissing
            case .unknown, .ready: nil
            }
        }
    }

    struct Device: Identifiable, Hashable {
        let id: UUID
        /// Nil when the device does not say its name.
        let name: String?
        /// dBm.
        let signal: Int
    }

    private(set) var availability = Availability.unknown
    /// The devices heard since the scan started, in the order they were found.
    private(set) var devices: [Device] = []

    @ObservationIgnored private var manager: CBCentralManager?
    @ObservationIgnored private var isScanning = false
    @ObservationIgnored private var peripherals: [UUID: CBPeripheral] = [:]
    @ObservationIgnored private var links: [UUID: BluetoothLink] = [:]
    @ObservationIgnored private var readiness = Awaited<Void>()
    @ObservationIgnored private var powerAlert: CBCentralManager?

    private func makeManager() -> CBCentralManager {
        if let manager { return manager }
        // The app shows its own message when Bluetooth is off.
        let manager = CBCentralManager(delegate: self, queue: .main, options: [CBCentralManagerOptionShowPowerAlertKey: false])
        self.manager = manager
        return manager
    }

    /// Shows the alert of iOS that leads to the Bluetooth switch: an app has no other way to it.
    func askToTurnOn() {
        powerAlert = CBCentralManager(delegate: nil, queue: .main, options: [CBCentralManagerOptionShowPowerAlertKey: true])
    }

    // MARK: Scan

    func startScan() {
        devices = []
        isScanning = true
        let manager = makeManager()
        availability = Availability(manager.state)
        if manager.state == .poweredOn { manager.scanForPeripherals(withServices: nil) }
    }

    func stopScan() {
        isScanning = false
        if manager?.state == .poweredOn { manager?.stopScan() }
    }

    // MARK: Connections

    /// Waits for iOS to say that Bluetooth can be used. Long, because the owner may be reading the
    /// permission request.
    func waitUntilReady() async throws {
        let manager = makeManager()
        availability = Availability(manager.state)
        if availability == .unknown { try await readiness.value(within: .seconds(30)) }
        if let problem = availability.problem { throw problem }
    }

    /// Finds a device again by its identifier, even one that was not heard by a scan.
    func connect(_ id: UUID, for link: BluetoothLink) -> CBPeripheral? {
        let manager = makeManager()
        guard let peripheral = peripherals[id] ?? manager.retrievePeripherals(withIdentifiers: [id]).first else { return nil }
        peripherals[id] = peripheral
        links[id] = link
        manager.connect(peripheral)
        return peripheral
    }

    func disconnect(_ peripheral: CBPeripheral, from link: BluetoothLink) {
        guard links[peripheral.identifier] === link else { return }
        links[peripheral.identifier] = nil
        if manager?.state == .poweredOn { manager?.cancelPeripheralConnection(peripheral) }
    }
}

extension BluetoothCentral: @MainActor CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        availability = Availability(central.state)
        if availability != .unknown { readiness.resolve(.success(())) }
        if availability == .ready {
            if isScanning { central.scanForPeripherals(withServices: nil) }
        } else {
            devices = []
            for link in links.values { link.didDisconnect() }
        }
    }

    func centralManager(
        _ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any], rssi RSSI: NSNumber
    ) {
        peripherals[peripheral.identifier] = peripheral
        let name = advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name
        // 127 means that the strength could not be measured.
        let signal = RSSI.intValue == 127 ? -100 : RSSI.intValue
        let device = Device(id: peripheral.identifier, name: name.flatMap { $0.isEmpty ? nil : $0 }, signal: signal)
        if let index = devices.firstIndex(where: { $0.id == device.id }) {
            devices[index] = device
        } else {
            devices.append(device)
        }
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        links[peripheral.identifier]?.didConnect()
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: (any Error)?) {
        links[peripheral.identifier]?.didDisconnect()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: (any Error)?) {
        guard let link = links[peripheral.identifier] else { return }
        if link.isLinked {
            link.didDisconnect()
        } else {
            // This is the end of the connection before: the new one was asked for too early.
            central.connect(peripheral)
        }
    }
}
