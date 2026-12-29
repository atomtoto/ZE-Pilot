import Foundation

/// The computers of a demo van. Their answers are built from the same definition the app decodes
/// with, so the demo goes through the whole engine.
public struct SimulatedVan: Sendable {
    private struct StoredFault {
        let code: [UInt8]
        let failureType: UInt8
        let status: UInt8
    }

    public let variant: VehicleVariant
    public private(set) var scenario: DemoScenario

    let definition: VehicleDefinition
    private let layouts: [String: String]
    private let missingEcus: Set<String>
    private var faults: [String: [StoredFault]]

    public init(definition: VehicleDefinition, variant: VehicleVariant, scenario: DemoScenario) {
        self.definition = definition
        self.variant = variant
        self.scenario = scenario
        let lowSupply = StoredFault(code: [0x05, 0x60], failureType: 0x16, status: 0x28)
        switch variant {
        case .ze33:
            layouts = ["lbc": "lbc.lg", "bcb": "bcb.7kw", "peb": "peb.inv"]
            missingEcus = ["lbc2", "tpms"]
            faults = ["evc": [lowSupply], "bcb": [StoredFault(code: [0x06, 0x6D], failureType: 0x16, status: 0x28)]]
        case .ze22:
            layouts = ["lbc": "lbc.aesc", "bcb": "bcb.gen1", "peb": "peb.gen1"]
            missingEcus = ["lbc2", "tpms", "vccu"]
            faults = ["evc": [lowSupply], "bcb": [StoredFault(code: [0x01, 0x12], failureType: 0x16, status: 0x28)]]
        }
    }

    mutating func change(to scenario: DemoScenario) {
        self.scenario = scenario
    }

    func model(at time: TimeInterval) -> DemoModel {
        DemoModel(
            variant: variant, scenario: scenario, time: time,
            usableEnergy: definition.variant(variant)?.usableEnergy ?? 0
        )
    }

    // MARK: Requests

    /// The message a computer sends back, or nil when there is no such computer or it sleeps.
    mutating func answer(_ request: [UInt8], to tx: UInt32, at time: TimeInterval) -> (rx: UInt32, message: [UInt8])? {
        guard scenario != .asleep, let service = request.first,
              let ecu = definition.ecus.first(where: { $0.tx == tx }), !missingEcus.contains(ecu.id) else { return nil }
        let message = switch service {
        case 0x21, 0x22: readData(request, of: ecu, at: time) ?? refusal(service, service == 0x21 ? 0x12 : 0x31)
        case 0x17, 0x19: readFaults(request, of: ecu) ?? refusal(service, 0x11)
        case 0x14: clearFaults(request, of: ecu) ?? refusal(service, 0x11)
        default: refusal(service, 0x11)
        }
        return (ecu.rx, message)
    }

    private func refusal(_ service: UInt8, _ code: UInt8) -> [UInt8] {
        [0x7F, service, code]
    }

    private func readData(_ request: [UInt8], of ecu: EcuDefinition, at time: TimeInterval) -> [UInt8]? {
        let echo = [request[0] + 0x40] + request.dropFirst()
        if request == definition.identification.send, ecu.hasIdentification { return echo + identification(of: ecu) }
        let entry = definition.requests.first { entry in
            entry.ecuId == ecu.id && entry.send == request && (entry.layoutId == nil || entry.layoutId == layouts[ecu.id])
        }
        return entry.map { echo + data($0.signals, length: $0.minimumLength, at: time) }
    }

    /// Made-up numbers, except the supplier that tells the version of the computer.
    private func identification(of ecu: EcuDefinition) -> [UInt8] {
        let identification = definition.identification
        var data = [UInt8](repeating: 0, count: identification.minimumLength)
        for field in identification.fields where field.format == .ascii {
            data.replaceSubrange(field.offset..<field.offset + field.length, with: repeatElement(UInt8(ascii: "0"), count: field.length))
        }
        let layout = ecu.layouts.first { $0.id == layouts[ecu.id] }
        for probe in layout?.probes ?? [] where probe.send == identification.send {
            data.replaceSubrange(probe.offset..<probe.offset + probe.ascii.count, with: probe.ascii)
        }
        return data
    }

    private func data(_ signals: [SignalDefinition], length: Int, at time: TimeInterval) -> [UInt8] {
        let model = model(at: time)
        var data = [UInt8](repeating: 0, count: length)
        for signal in signals {
            if signal.kind == .text {
                if signal.id == "vehicle.vin" { SignalEncoder.write(DemoModel.vin, as: signal, into: &data) }
                continue
            }
            for element in 0..<(signal.array?.count ?? 1) {
                if let value = model.value(of: signal.id, element: element + (signal.array?.firstIndex ?? 0)) {
                    SignalEncoder.write(value, as: signal, element: element, into: &data)
                } else {
                    SignalEncoder.writeUnavailable(signal, element: element, into: &data)
                }
            }
        }
        return data
    }

    // MARK: Faults

    private func readFaults(_ request: [UInt8], of ecu: EcuDefinition) -> [UInt8]? {
        guard let definition = ecu.faults(layout: layouts[ecu.id]) else { return nil }
        let stored = faults[ecu.id] ?? []
        if request == definition.query.send {
            switch definition.query.format {
            case .uds: return [0x59] + request.dropFirst().prefix(1) + [0xFF] + stored.flatMap { $0.code + [$0.failureType, $0.status] }
            case .kwp: return [0x57, UInt8(stored.count)] + stored.flatMap { $0.code + [$0.status] }
            }
        }
        guard request.count == 6, request[1] == 0x06,
              let fault = stored.first(where: { $0.code + [$0.failureType] == Array(request[2...4]) }),
              let detail = definition.details.first(where: { $0.record == request[5] }) else { return nil }
        let value = Self.demoDetail(detail.kind)
        let bytes = (0..<detail.length).reversed().map { UInt8(value >> ($0 * 8) & 0xFF) }
        return [0x59, 0x06] + fault.code + [fault.failureType, fault.status, detail.record] + bytes
    }

    private static func demoDetail(_ kind: FaultDetailKind) -> Int {
        switch kind {
        case .distance, .lastSeenAt: 47930
        case .firstSeenAt: 46500
        case .distancePresent: 12
        case .occurrences: 3
        case .cyclesSince: 9
        }
    }

    private mutating func clearFaults(_ request: [UInt8], of ecu: EcuDefinition) -> [UInt8]? {
        guard ecu.faults(layout: layouts[ecu.id])?.clear == request else { return nil }
        faults[ecu.id] = nil
        return [0x54]
    }

    // MARK: Broadcasts

    /// The frames the van sends by itself. A sleeping van sends none.
    func broadcastFrames(at time: TimeInterval) -> [CanFrame] {
        guard scenario != .asleep else { return [] }
        return definition.broadcasts.map { frame in
            CanFrame(id: frame.frame, data: data(frame.signals, length: max(8, frame.minimumLength), at: time))
        }
    }
}
