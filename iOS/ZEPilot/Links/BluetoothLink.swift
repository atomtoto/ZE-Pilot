import CoreBluetooth
import Foundation
import ZEPilotCore

/// An adapter over Bluetooth LE. Each maker hides the serial port behind other identifiers: the
/// likely ones are tried in order, and the first that answers `ATI` is kept.
final class BluetoothLink: NSObject, AdapterLink {
    private struct Port {
        let candidate: GattCandidate
        let notify: CBCharacteristic
        let write: CBCharacteristic
    }

    private static let connectionTime = Duration.seconds(15)
    private static let discoveryTime = Duration.seconds(10)
    private static let answerTime = Duration.seconds(3)

    nonisolated let label: String
    private(set) var problem: ConnectionProblem?
    private(set) var incoming: AsyncStream<[UInt8]>

    private let id: UUID
    private let central: BluetoothCentral
    private let matcher: BleProfileMatcher
    private let names: AdapterNames
    private var output: AsyncStream<[UInt8]>.Continuation
    private var peripheral: CBPeripheral?
    private var port: Port?
    /// The port that worked last time, tried first when the link is opened again.
    private var knownPort: GattCandidate?
    /// What a port under trial answered. Nil once the port is chosen.
    private var trialAnswer: [UInt8]?
    private var undiscoveredServices = 0
    private var lastWrite: Task<Void, any Error>?

    private let connected = Awaited<Void>()
    private let discovered = Awaited<Void>()
    private let subscribed = Awaited<Void>()
    private let answered = Awaited<Void>()
    private let written = Awaited<Void>()
    private let gate = WriteGate()

    init(id: UUID, name: String, central: BluetoothCentral, catalog: AdapterCatalog) {
        self.id = id
        label = name
        self.central = central
        matcher = BleProfileMatcher(catalog: catalog)
        names = catalog.names
        (incoming, output) = AsyncStream.makeStream()
    }

    // MARK: AdapterTransport

    func open() async throws {
        close()
        problem = nil
        do {
            try await central.waitUntilReady()
            try await connected.value(within: Self.connectionTime) {
                peripheral = central.connect(id, for: self)
                peripheral?.delegate = self
                if peripheral == nil { connected.resolve(.failure(ConnectionProblem.silent)) }
            }
            try await choosePort(among: try await services())
        } catch {
            problem = error as? ConnectionProblem ?? central.availability.problem ?? .silent
            close()
            throw error
        }
    }

    func write(_ bytes: [UInt8]) async throws {
        // Two pieces of different lines must never be mixed.
        let previous = lastWrite
        let task = Task {
            _ = await previous?.result
            try await send(bytes)
        }
        lastWrite = task
        try await withTaskCancellationHandler { try await task.value } onCancel: { task.cancel() }
    }

    func close() {
        if let peripheral { central.disconnect(peripheral, from: self) }
        peripheral?.delegate = nil
        peripheral = nil
        isLinked = false
        port = nil
        trialAnswer = nil
        lastWrite?.cancel()
        failWaiters()
        output.finish()
    }

    // MARK: Called by the central

    /// The phone is connected to the device, whatever is behind it.
    private(set) var isLinked = false

    func didConnect() {
        isLinked = true
        connected.resolve(.success(()))
    }

    func didDisconnect() {
        isLinked = false
        port = nil
        failWaiters()
        output.finish()
    }

    private func failWaiters() {
        for waiter in [connected, discovered, subscribed, answered, written] {
            waiter.resolve(.failure(SessionError.disconnected))
        }
        gate.close()
    }

    // MARK: Finding the serial port

    private func services() async throws -> [CBService] {
        guard let peripheral else { throw SessionError.disconnected }
        try await discovered.value(within: Self.discoveryTime) { peripheral.discoverServices(nil) }
        return peripheral.services ?? []
    }

    private func choosePort(among services: [CBService]) async throws {
        var candidates = matcher.candidates(services: services.compactMap(DiscoveredService.init))
        if let knownPort, let index = candidates.firstIndex(of: knownPort) {
            candidates.insert(candidates.remove(at: index), at: 0)
        }
        for candidate in candidates {
            guard let port = Self.port(candidate, in: services) else { continue }
            if try await answers(port) {
                knownPort = candidate
                (incoming, output) = AsyncStream.makeStream()
                trialAnswer = nil
                return
            }
        }
        throw Self.problem(name: label, hasCandidates: !candidates.isEmpty, names: names)
    }

    /// Why no port answered. A device with the name of an adapter is not another kind of device: it is
    /// only silent.
    static func problem(name: String, hasCandidates: Bool, names: AdapterNames) -> ConnectionProblem {
        hasCandidates && names.match(name) != nil ? .silent : .notAnAdapter
    }

    private static func port(_ candidate: GattCandidate, in services: [CBService]) -> Port? {
        guard let service = services.first(where: { BluetoothUUID($0.uuid.uuidString) == candidate.service }) else { return nil }
        func characteristic(_ uuid: BluetoothUUID) -> CBCharacteristic? {
            service.characteristics?.first { BluetoothUUID($0.uuid.uuidString) == uuid }
        }
        guard let notify = characteristic(candidate.notify), let write = characteristic(candidate.write) else { return nil }
        return Port(candidate: candidate, notify: notify, write: write)
    }

    /// Asks the adapter who it is. A port that stays silent is not the serial port.
    private func answers(_ port: Port) async throws -> Bool {
        guard let peripheral else { throw SessionError.disconnected }
        self.port = port
        trialAnswer = []
        do {
            try await subscribed.value(within: Self.answerTime) { peripheral.setNotifyValue(true, for: port.notify) }
            try await write(Array("ATI\r".utf8))
            if trialAnswer?.contains(UInt8(ascii: ">")) != true { try await answered.value(within: Self.answerTime) }
            return true
        } catch let error where error is Awaited<Void>.TimedOut || error is CBError || error is CBATTError {
            peripheral.setNotifyValue(false, for: port.notify)
            return false
        }
    }

    // MARK: Writing

    private func send(_ bytes: [UInt8]) async throws {
        guard let peripheral, let port, peripheral.state == .connected else { throw SessionError.disconnected }
        let type: CBCharacteristicWriteType = port.candidate.writeType == .withResponse ? .withResponse : .withoutResponse
        let size = max(1, peripheral.maximumWriteValueLength(for: type))
        for start in stride(from: 0, to: bytes.count, by: size) {
            let piece = Data(bytes[start..<min(bytes.count, start + size)])
            switch type {
            case .withResponse:
                try await written.value(within: Self.answerTime) { peripheral.writeValue(piece, for: port.write, type: type) }
            default:
                try await gate.pass(hasRoom: peripheral.canSendWriteWithoutResponse, within: Self.answerTime)
                peripheral.writeValue(piece, for: port.write, type: type)
            }
        }
    }
}

extension BluetoothLink: @MainActor CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: (any Error)?) {
        let services = peripheral.services ?? []
        undiscoveredServices = services.count
        if services.isEmpty { discovered.resolve(.success(())) }
        for service in services { peripheral.discoverCharacteristics(nil, for: service) }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: (any Error)?) {
        undiscoveredServices -= 1
        if undiscoveredServices == 0 { discovered.resolve(.success(())) }
    }

    func peripheral(
        _ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: (any Error)?
    ) {
        // The end of the notifications of the previous trial is announced here too.
        guard characteristic == port?.notify, characteristic.isNotifying || error != nil else { return }
        subscribed.resolve(error.map { .failure($0) } ?? .success(()))
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        guard characteristic == port?.notify, let value = characteristic.value else { return }
        guard trialAnswer != nil else {
            output.yield(Array(value))
            return
        }
        trialAnswer?.append(contentsOf: value)
        if value.contains(UInt8(ascii: ">")) { answered.resolve(.success(())) }
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        written.resolve(error.map { .failure($0) } ?? .success(()))
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        gate.open()
    }
}

extension DiscoveredService {
    init?(_ service: CBService) {
        guard let uuid = BluetoothUUID(service.uuid.uuidString) else { return nil }
        self.init(uuid: uuid, characteristics: (service.characteristics ?? []).compactMap { characteristic in
            BluetoothUUID(characteristic.uuid.uuidString).map { Characteristic(uuid: $0, properties: .init(characteristic.properties)) }
        })
    }
}

extension Set<DiscoveredService.Characteristic.Property> {
    init(_ properties: CBCharacteristicProperties) {
        let known: [(CBCharacteristicProperties, Element)] = [
            (.read, .read), (.write, .write), (.writeWithoutResponse, .writeWithoutResponse),
            (.notify, .notify), (.indicate, .indicate),
        ]
        self = Set(known.filter { properties.contains($0.0) }.map(\.1))
    }
}
