import Foundation
import Testing
@testable import ZEPilotCore

@Suite struct DefinitionTests {
    let definition = VehicleDefinition.kangoo

    @Test func readsTheSharedDefinition() {
        #expect(definition.variants.map(\.id) == [.ze33, .ze22])
        #expect(definition.ecu("evc")?.tx == 0x7E4)
        #expect(definition.origins(of: "cell.70").map(\.ecuId) == ["lbc"])
        #expect(definition.origins(of: "charge.status").first?.ecuId == nil)
        #expect(definition.identityRequests == [[0x21, 0x81]])
    }

    /// The first occurrence is replaced, so that a single entry is wrong.
    @Test(arguments: [
        ("\"schema\": 1", "\"schema\": 2", "schema 2 is not supported"),
        ("\"send\": \"222002\"", "\"send\": \"2E2002\"", "2E2002 is not a read request"),
        ("\"send\": \"222002\"", "\"send\": \"1003\"", "1003 is not a read request"),
        ("\"send\": \"222002\"", "\"send\": \"22200\"", "22200"),
        ("\"clear\": \"14FFFFFF\"", "\"clear\": \"14FF00FF\"", "clear must be 14FFFFFF"),
        ("\"layout\": \"lbc.lg\"", "\"layout\": \"lbc.other\"", "unknown layout lbc.other"),
        ("\"ecu\": \"cluster\"", "\"ecu\": \"dashboard\"", "unknown ecu dashboard"),
        ("\"offset\": 0, \"length\": 2", "\"offset\": 1, \"length\": 2", "bytes past the minimum length"),
        ("\"offset\": 0, \"length\": 2", "\"offset\": 0, \"length\": 5", "wrong length"),
        ("\"scale\": 0.02", "\"scale\": 0", "wrong scale"),
        ("\"lbc.outputLimit\"], \"tolerance\"", "\"battery.soc\"], \"tolerance\"", "the units differ"),
        ("\"readServices\": [\"19\"", "\"readServices\": [\"2E\"", "2E is not a read service"),
    ])
    func refusesAWrongDefinition(_ old: String, _ new: String, _ message: String) throws {
        var text = String(decoding: ProtocolFiles.definitionData, as: UTF8.self)
        text.replaceSubrange(try #require(text.range(of: old)), with: new)
        let error = #expect(throws: DefinitionError.self) { try VehicleDefinition.decode(Data(text.utf8)) }
        #expect(error?.message.contains(message) == true, "\(error?.message ?? "")")
    }

    @Test func refusesSomethingElse() {
        #expect(throws: DefinitionError.self) { try VehicleDefinition.decode(Data("[]".utf8)) }
        #expect(throws: DefinitionError.self) { try VehicleDefinition.decode(Data()) }
    }

    @Test func readsTheIdentification() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            guard case .positive(let data) = try await harness.request("lbc", "2180") else {
                Issue.record("no answer")
                return
            }
            #expect(!harness.definition.identification.decode(data).isEmpty)
            #expect(harness.definition.identification.decode([1, 2]).isEmpty)
        }
    }
}

@Suite struct ReadingTests {
    let now = VirtualTime.start

    @Test func isCurrentForThreePeriods() {
        #expect(Reading.lifetime(period: 1, rate: .normal) == 5)
        #expect(Reading.lifetime(period: 10, rate: .normal) == 30)
        #expect(Reading.lifetime(period: 10, rate: .slow) == 90)
        let reading = Reading.sample("vehicle.speed", 50, at: now, lifetime: 5)
        #expect(reading.isFresh(at: now.addingTimeInterval(5)))
        #expect(!reading.isFresh(at: now.addingTimeInterval(5.1)))
        #expect(!Reading.sample("vehicle.speed", nil, at: now, status: .invalid).isFresh(at: now))
        // The clock was set back: the age is not known.
        #expect(!reading.isFresh(at: now.addingTimeInterval(-60)))
    }

    @Test(arguments: [
        (["charge.mode": 1.0, "vehicle.speed": 0], VehicleActivity.charging),
        (["charge.mode": 3], .charging),
        (["charge.status": 3], .charging),
        (["charge.mode": 2, "vehicle.key": 0], .parked),
        (["vehicle.speed": 12, "vehicle.key": 1], .driving),
        (["vehicle.speed": 0, "vehicle.key": 1], .ready),
        (["vehicle.speed": 0, "vehicle.key": 0], .parked),
        (["vehicle.key": 1], .unknown),
        (["vehicle.speed": 0], .unknown),
        ([:], .unknown),
    ])
    func tellsTheActivity(_ values: [String: Double], _ activity: VehicleActivity) {
        let readings = values.reduce(into: [:]) { $0[$1.key] = Reading.sample($1.key, $1.value, at: now) }
        #expect(VehicleActivity(readings: readings, at: now) == activity)
        #expect(VehicleActivity(readings: readings, at: now.addingTimeInterval(11)) == .unknown)
    }

    @Test func calculatesNothingFromAPart() {
        var readings = (1...96).reduce(into: [:]) { $0["cell.\($1)"] = Reading.sample("cell.\($1)", 3.9, at: now) }
        readings["cell.50"] = .sample("cell.50", 3.9, at: now.addingTimeInterval(-11))
        let results = DerivedValues.calculate(from: readings, cells: 96, at: now)
        #expect(results.map(\.signalId) == ["derived.cell.count"])
        #expect(results.first?.value == 95)
        readings["cell.50"] = .sample("cell.50", 3.9, at: now.addingTimeInterval(-9))
        let complete = DerivedValues.calculate(from: readings, cells: 96, at: now)
        #expect(complete.count == 8)
        // As old as the oldest cell, and stale with it.
        #expect(complete.allSatisfy { $0.date == now.addingTimeInterval(-9) && !$0.isFresh(at: now.addingTimeInterval(1.1)) })
    }
}
