import Foundation
import Testing
@testable import ZEPilotCore

@Suite(.timeLimit(.minutes(1))) struct SimulatorTests {
    let definition = VehicleDefinition.kangoo

    @Test func encodesWhatTheDecoderReads() {
        for signal in definition.signalOrigins.map(\.signal) where signal.kind == .number {
            let lowest = max(signal.minimum ?? 0, signal.add), highest = signal.maximum ?? 50
            for share in [0.1, 0.5, 0.9] {
                let value = lowest + (highest - lowest) * share
                let elements = signal.array?.count ?? 1
                var data = [UInt8](repeating: 0xFF, count: signal.endOffset)
                for element in 0..<elements { SignalEncoder.write(value, as: signal, element: element, into: &data) }
                let decoded = SignalDecoder.decode(signal, from: data)
                #expect(decoded.count == elements)
                // A few raw values mean "not available": the encoder may land on one.
                for found in decoded.compactMap(\.value) {
                    let reachable = signal.scale * Double(UInt64(1) << (signal.isSigned ? signal.bitLength - 1 : signal.bitLength)) + signal.add
                    #expect(abs(found - min(value, reachable)) <= abs(signal.scale) * 1.001, "\(signal.id)")
                }
            }
        }
    }

    @Test func encodingLeavesOtherBitsAlone() throws {
        let frame = try #require(definition.broadcasts.first { $0.id == "frame.654" })
        let signal = try #require(frame.signals.first { $0.id == "vehicle.dashboardSoc" })
        var data = [UInt8](repeating: 0xFF, count: 8)
        SignalEncoder.write(0, as: signal, into: &data)
        #expect(Hex.string(data) == "FFFFFF80FFFFFFFF")
    }

    /// Every combination of formatting an adapter may come with gives the same values.
    @Test(arguments: [false, true], [false, true])
    func survivesOddFormatting(spaces: Bool, echo: Bool) async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.insertSpaces = spaces
        quirks.echo = echo
        quirks.chunkSize = 7
        quirks.latency = 0.03
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            #expect(try await harness.request("evc", "222002") == .positive([0x0E, 0x10]))
            guard case .positive(let cells) = try await harness.request("lbc", "2141") else {
                Issue.record("no cells")
                return
            }
            #expect(cells.count == 124)
            #expect(try await !harness.session.listen(to: 0x654, for: 0.7).isEmpty)
        }
    }

    @Test func breaksTheLinkAfterTheGivenCommands() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.disconnectAfter = 20
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect() // 15 commands
            await #expect(throws: SessionError.disconnected) { try await harness.request("evc", "222002") }
            #expect(harness.sent.last == "03222002")
        }
    }

    @Test(arguments: VehicleVariant.allCases)
    func hasTheRightComputers(_ variant: VehicleVariant) {
        var van = SimulatedVan(definition: definition, variant: variant, scenario: .parked)
        let silent = definition.ecus.filter { van.answer([0x21, 0x80], to: $0.tx, at: 0) == nil }.map(\.id)
        #expect(silent == (variant == .ze33 ? ["lbc2", "tpms"] : ["lbc2", "vccu", "tpms"]))
    }

    private static func layouts(_ variant: VehicleVariant) -> [String] {
        variant == .ze33 ? ["lbc.lg", "bcb.7kw", "peb.inv"] : ["lbc.aesc", "bcb.gen1", "peb.gen1"]
    }

    @Test(arguments: VehicleVariant.allCases)
    func hasItsLayouts(_ variant: VehicleVariant) async throws {
        var van = SimulatedVan(definition: definition, variant: variant, scenario: .parked)
        var found: [String?] = []
        for id in ["lbc", "bcb", "peb"] {
            let ecu = definition[ecu: id]
            found.append(try await LayoutDetector.detect(ecu) { send in
                DiagnosticReply.interpret([van.answer(send, to: ecu.tx, at: 0)!.message], request: send)
            })
        }
        #expect(found == Self.layouts(variant))
    }

    @Test func saysThatTheChargeIsOverWhenFull() {
        let model = DemoModel(variant: .ze33, scenario: .charging, time: 1000, usableEnergy: 33)
        #expect(model.soc == 100)
        #expect(model.value(of: "charge.mode", element: 0) == 0)
        #expect(model.value(of: "charge.status", element: 0) == 2)
        #expect(model.value(of: "charge.finished", element: 0) == 1)
        #expect(model.value(of: "charge.timeLeft", element: 0) == nil)
        // The cable is still in, but nothing flows any more.
        #expect(model.value(of: "charge.plug", element: 0) == 2)
        #expect(model.mainsPower == 0 && model.power == 0 && model.current == 0)
    }

    /// Asks the demo van everything the definition knows, as the app does.
    private func answers(_ variant: VehicleVariant, _ scenario: DemoScenario) -> [String: DecodedSignal] {
        var van = SimulatedVan(definition: definition, variant: variant, scenario: scenario)
        var found: [String: DecodedSignal] = [:]
        for request in definition.requests where request.layoutId.map(Self.layouts(variant).contains) ?? true {
            guard let answer = van.answer(request.send, to: definition[ecu: request.ecuId].tx, at: 40),
                  case .positive(let data) = DiagnosticReply.interpret([answer.message], request: request.send) else { continue }
            for value in request.decode(data) ?? [] { found[value.id] = value }
        }
        for broadcast in definition.broadcasts {
            guard let frame = van.broadcastFrames(at: 40).first(where: { $0.id == broadcast.frame }) else { continue }
            for value in broadcast.decode(frame.data) ?? [] { found[value.id] = value }
        }
        return found
    }

    /// No demo screen may be empty: only what a real van would not have now is missing.
    @Test(arguments: VehicleVariant.allCases, [DemoScenario.parked, .driving, .charging])
    func hasAValueForEverything(_ variant: VehicleVariant, _ scenario: DemoScenario) {
        let missing = Set(answers(variant, scenario).values.filter { !$0.isValid }.map(\.id))
        var expected: Set<String> = ["vehicle.cruiseSpeed"]
        if scenario != .charging {
            expected.insert("charge.timeLeft")
            // This charger cannot tell a voltage near zero.
            if variant == .ze22 { expected.insert("charger.mainsVoltage") }
        }
        // The empty places of the pack.
        if variant == .ze33 {
            expected.formUnion((1...24).filter { $0 > 17 || $0.isMultiple(of: 3) }.map { "module.\($0)" })
        }
        #expect(missing == expected)
    }

    @Test func valuesAgreeWithEachOther() throws {
        let charging = answers(.ze33, .charging), driving = answers(.ze33, .driving), parked = answers(.ze33, .parked)
        func value(_ id: String, _ answers: [String: DecodedSignal]) throws -> Double { try #require(answers[id]?.value, "\(id)") }

        // 7.2 kW at 230 V, of which 92 % reach the battery.
        #expect(try abs(value("charger.mainsCurrent", charging) * value("charger.mainsVoltage", charging) / 1000 - 7.2) < 0.05)
        #expect(try abs(value("charger.outputPower", charging) - 6.62) < 0.05)
        #expect(try abs(value("charger.outputCurrent", charging) - value("battery.current", charging)) < 0.3)
        #expect(try value("charger.state", charging) == 85 && value("charger.state", parked) == 1)
        #expect(try value("vehicle.startRefusal", charging) == 1 && value("vehicle.startRefusal", parked) == 0)

        #expect(try value("battery.temperatureMax", driving) == value("lbc.temperatureMax", driving))
        #expect(try value("motor.statorTemperature", driving) == 47 && value("motor.statorTemperature", parked) == 32)
        #expect(try value("vehicle.parkingBrake", driving) == 0 && value("vehicle.parkingBrake", parked) == 1)
        #expect(try value("vehicle.odometer", driving) - value("lbc.distance", driving) == 5)
        #expect(try abs(value("lbc.capacity", driving) - 107.4) < 0.1)
        #expect(try value("trip.distance", driving) > 36 && value("trip.distance", parked) == 36)
        #expect(try value("trip.energy", driving) > 6.4 && value("trip.energy", parked) == 6.4)
    }

    @Test func distanceIsTheIntegralOfTheSpeed() {
        func model(_ time: Double) -> DemoModel {
            DemoModel(variant: .ze33, scenario: .driving, time: time, usableEnergy: 33)
        }
        let sum = stride(from: 0.05, to: 300, by: 0.1).reduce(0) { $0 + model($1).speed * 0.1 / 3600 }
        #expect(abs(model(300).distance - sum) < 0.0001)
    }

    @Test func fillsTheModulesOfThe33kWhPack() {
        let model = DemoModel(variant: .ze33, scenario: .parked, time: 0, usableEnergy: 33)
        let filled = (1...24).filter { model.moduleTemperature($0) != nil }
        #expect(filled == [1, 2, 4, 5, 7, 8, 10, 11, 13, 14, 16, 17])
    }
}
