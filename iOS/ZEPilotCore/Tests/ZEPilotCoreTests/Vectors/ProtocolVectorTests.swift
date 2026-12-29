import Testing
@testable import ZEPilotCore

/// The replies both apps must read the same way.
@Suite struct ProtocolVectorTests {
    struct IsoTpCase: Decodable, CustomTestStringConvertible {
        let name: String
        let id: String
        let frames: [[String]]
        let messages: [String]?
        let error: String?
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("isotp", as: IsoTpCase.self))
    func isoTp(_ vector: IsoTpCase) throws {
        let frames = vector.frames.map { CanFrame(id: Hex.number($0[0])!, data: bytes($0[1])) }
        let id = Hex.number(vector.id)!
        guard let expected = vector.error else {
            #expect(try IsoTpAssembler.assemble(frames, from: id).map(Hex.string) == vector.messages)
            return
        }
        let error = #expect(throws: IsoTpError.self) { try IsoTpAssembler.assemble(frames, from: id) }
        switch error {
        case .unexpectedSequence: #expect(expected == "unexpectedSequence")
        case .incomplete: #expect(expected == "incomplete")
        case .malformed: #expect(expected == "malformed")
        case nil: break
        }
    }

    struct ElmCase: Decodable, CustomTestStringConvertible {
        let name: String
        let command: String?
        let text: String
        let frames: [[String]]?
        let payload: String?
        let lines: [String]?
        let failure: String?
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("elm-replies", as: ElmCase.self))
    func elmReply(_ vector: ElmCase) throws {
        let reply = ElmReplyParser.parse(vector.text, command: vector.command)
        if let frames = vector.frames {
            #expect(reply == .frames(frames.map { CanFrame(id: Hex.number($0[0])!, data: bytes($0[1])) }))
        } else if let payload = vector.payload {
            #expect(reply == .payload(bytes(payload)))
        } else if let lines = vector.lines {
            #expect(reply == .text(lines))
        } else {
            #expect(reply == .failure(try #require(ElmFailure(rawValue: vector.failure!))))
        }
    }

    struct ReplyCase: Decodable, CustomTestStringConvertible {
        let name: String
        let request: String
        let message: String
        let positive: String?
        let negative: String?
        let negativeName: String?
        let mismatch: Bool?
        let pending: Bool?
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("replies", as: ReplyCase.self))
    func diagnosticReply(_ vector: ReplyCase) throws {
        let reply = DiagnosticReply.interpret([bytes(vector.message)], request: bytes(vector.request))
        switch reply {
        case .positive(let data): #expect(Hex.string(data) == vector.positive)
        case .negative(let code):
            #expect(Hex.string([code.value]) == vector.negative)
            #expect(code.name == vector.negativeName)
        case .mismatch: #expect(vector.mismatch == true)
        case .pending: #expect(vector.pending == true)
        }
    }

    struct PolicyCase: Decodable, CustomTestStringConvertible {
        let bytes: String?
        let read: Bool?
        let clear: String?
        let ecu: String?
        let allowed: Bool?
        var testDescription: String { bytes ?? "\(clear ?? "") \(ecu ?? "")" }
    }

    @Test(arguments: ProtocolFiles.cases("policy", as: PolicyCase.self))
    func policy(_ vector: PolicyCase) throws {
        let policy = VehicleDefinition.kangoo.policy
        if let request = vector.bytes {
            let isAllowed = (try? policy.validateRead(bytes(request))) != nil
            #expect(isAllowed == vector.read)
        } else {
            let isAllowed = (try? policy.validateClear(bytes(vector.clear!), ecu: vector.ecu!)) != nil
            #expect(isAllowed == vector.allowed)
        }
    }

    struct ConsoleCase: Decodable, CustomTestStringConvertible {
        let text: String
        let adapter: String?
        let vehicle: String?
        let refusal: String?
        var testDescription: String { "\"\(text)\"" }
    }

    @Test(arguments: ProtocolFiles.cases("console", as: ConsoleCase.self))
    func console(_ vector: ConsoleCase) {
        switch ConsoleGuard(policy: VehicleDefinition.kangoo.policy).check(vector.text) {
        case .adapterCommand(let command): #expect(command.text == vector.adapter)
        case .vehicleRequest(let request): #expect(Hex.string(request) == vector.vehicle)
        case .refused(let refusal):
            let name = switch refusal {
            case .empty: "empty"
            case .notHex: "notHex"
            case .tooLong: "tooLong"
            case .writesToTheVan: "writesToTheVan"
            case .changesTheAdapter: "changesTheAdapter"
            }
            #expect(name == vector.refusal)
        }
    }

    struct BleCase: Decodable, CustomTestStringConvertible {
        struct Service: Decodable {
            struct Characteristic: Decodable {
                let uuid: BluetoothUUID
                let properties: Set<DiscoveredService.Characteristic.Property>
            }
            let uuid: BluetoothUUID
            let characteristics: [Characteristic]
        }
        struct Candidate: Decodable, Equatable {
            let service, notify, write, writeType: String
        }
        let name: String
        let services: [Service]
        let candidates: [Candidate]
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("ble-profiles", as: BleCase.self))
    func bleProfiles(_ vector: BleCase) {
        let services = vector.services.map { service in
            DiscoveredService(uuid: service.uuid, characteristics: service.characteristics.map {
                .init(uuid: $0.uuid, properties: $0.properties)
            })
        }
        let candidates = BleProfileMatcher(catalog: ProtocolFiles.adapters).candidates(services: services).map {
            BleCase.Candidate(
                service: $0.service.description, notify: $0.notify.description,
                write: $0.write.description, writeType: $0.writeType.rawValue
            )
        }
        #expect(candidates == vector.candidates)
    }
}
