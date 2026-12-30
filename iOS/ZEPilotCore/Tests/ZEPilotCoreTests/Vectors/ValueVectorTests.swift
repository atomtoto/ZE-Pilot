import Foundation
import Testing
@testable import ZEPilotCore

/// The values both apps must find in the same bytes.
@Suite struct ValueVectorTests {
    let definition = VehicleDefinition.kangoo

    struct SignalCase: Decodable, CustomTestStringConvertible {
        let name: String
        let request: String?
        let frame: String?
        let layout: String?
        let data: String
        let values: [String: Double]
        let invalid: [String]?
        let texts: [String: String]?
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("signals", as: SignalCase.self))
    func signals(_ vector: SignalCase) throws {
        let data = bytes(vector.data)
        var decoded: [DecodedSignal] = []
        if let request = vector.request {
            let entries = definition.requests.filter {
                $0.send == bytes(request) && ($0.layoutId == nil || $0.layoutId == vector.layout)
            }
            #expect(!entries.isEmpty)
            decoded = entries.compactMap { $0.decode(data) }.flatMap(\.self)
        } else {
            let frame = try #require(definition.broadcasts.first { $0.frame == Hex.number(vector.frame!) })
            decoded = frame.decode(data) ?? []
        }
        let byId = Dictionary(grouping: decoded, by: \.id)
        for (id, expected) in vector.values {
            let found = try #require(byId[id]?.first, "\(id) was not decoded")
            let value = try #require(found.value, "\(id) is not available")
            #expect(abs(value - expected) <= 0.0001, "\(id)")
        }
        for id in vector.invalid ?? [] {
            let found = try #require(byId[id]?.first, "\(id) was not decoded")
            #expect(!found.isValid, "\(id)")
        }
        for (id, expected) in vector.texts ?? [:] {
            #expect(byId[id]?.first?.text == expected)
        }
        if vector.values.isEmpty, vector.invalid == nil, vector.texts == nil { #expect(decoded.isEmpty) }
    }

    struct DerivedCase: Decodable, CustomTestStringConvertible {
        let name: String
        let inputs: [String: Double]
        let values: [String: Double]
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("derived", as: DerivedCase.self))
    func derived(_ vector: DerivedCase) {
        let now = VirtualTime.start
        let readings = vector.inputs.reduce(into: [:]) { $0[$1.key] = Reading.sample($1.key, $1.value, at: now) }
        let results = DerivedValues.calculate(from: readings, cells: 96, at: now)
        #expect(Set(results.map(\.signalId)) == Set(vector.values.keys))
        for result in results {
            #expect(abs(result.value! - vector.values[result.signalId]!) < 0.0001)
        }
    }

    struct TwinCase: Decodable, CustomTestStringConvertible {
        let name: String
        let ids: [String]
        let values: [String: Double]
        let shown: [String]
        let differing: [String]
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("twins", as: TwinCase.self))
    func twins(_ vector: TwinCase) {
        let found = definition.distinctValues(vector.ids) { vector.values[$0] }
        #expect(found.ids == vector.shown)
        #expect(found.differing == Set(vector.differing))
    }

    struct FaultCase: Decodable, CustomTestStringConvertible {
        struct Expected: Decodable {
            let code: String
            let active, stored, highVoltage: Bool
            let title, failure: String?
        }
        let name: String
        let format: FaultFormat
        let ecu: String
        let layout: String?
        let data: String
        let faults: [Expected]?
        let unreadable: Bool?
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("faults", as: FaultCase.self))
    func faults(_ vector: FaultCase) throws {
        let parser = FaultParser(ecuId: vector.ecu, layoutId: vector.layout, catalog: definition.faultCatalog)
        let faults = parser.parse(bytes(vector.data), format: vector.format)
        if vector.unreadable == true {
            #expect(faults == nil)
            return
        }
        let expected = try #require(vector.faults)
        let found = try #require(faults)
        try #require(found.count == expected.count)
        for (fault, expected) in zip(found, expected) {
            #expect(fault.codeText == expected.code)
            #expect(fault.isActive == expected.active)
            #expect(fault.isStored == expected.stored)
            #expect(fault.title?.en == expected.title)
            #expect(fault.failure?.en == expected.failure)
            #expect(fault.highVoltage == expected.highVoltage)
        }
    }

    struct LayoutCase: Decodable, CustomTestStringConvertible {
        let name: String
        let ecu: String
        let answers: [String: String]
        let layout: String?
        var testDescription: String { name }
    }

    @Test(arguments: ProtocolFiles.cases("layouts", as: LayoutCase.self))
    func layouts(_ vector: LayoutCase) async throws {
        var asked: [String] = []
        let layout = try await LayoutDetector.detect(definition[ecu: vector.ecu]) { send in
            asked.append(Hex.string(send))
            return vector.answers[Hex.string(send)].map { .positive(bytes($0)) } ?? .negative(.requestOutOfRange)
        }
        #expect(layout == vector.layout)
        #expect(Set(asked).count == asked.count, "a probe was asked twice")
    }

    struct SimulatorCase: Decodable, CustomTestStringConvertible {
        let variant: VehicleVariant
        let scenario: DemoScenario
        let time: Double
        let values: [String: [Double]]
        var testDescription: String { "\(variant) \(scenario) \(time) s" }
    }

    /// The demo van is asked like a real one: each value goes through its bytes.
    @Test(arguments: ProtocolFiles.cases("simulator", as: SimulatorCase.self))
    func simulator(_ vector: SimulatorCase) throws {
        var van = SimulatedVan(definition: definition, variant: vector.variant, scenario: vector.scenario)
        let frames = van.broadcastFrames(at: vector.time)
        var found: [String: Double] = [:]
        for request in definition.requests {
            guard let answer = van.answer(request.send, to: definition[ecu: request.ecuId].tx, at: vector.time),
                  case .positive(let data) = DiagnosticReply.interpret([answer.message], request: request.send) else { continue }
            for value in request.decode(data) ?? [] where found[value.id] == nil { found[value.id] = value.value }
        }
        for broadcast in definition.broadcasts {
            let frame = try #require(frames.first { $0.id == broadcast.frame })
            for value in broadcast.decode(frame.data) ?? [] { found[value.id] = value.value }
        }
        for (id, expected) in vector.values {
            let value = try #require(found[id], "\(id) is missing")
            #expect(abs(value - expected[0]) <= expected[1], "\(id): \(value), expected \(expected[0])")
        }
    }
}

extension Reading {
    static func sample(
        _ id: String, _ value: Double?, at date: Date, status: Status = .valid, lifetime: TimeInterval = 10
    ) -> Reading {
        Reading(signalId: id, value: value, text: nil, raw: [], date: date, status: status, lifetime: lifetime)
    }
}
