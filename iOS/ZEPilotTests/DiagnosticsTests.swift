import Foundation
import Testing
import ZEPilotCore
@testable import ZEPilot

struct DiagnosticsTests {
    private func scan(_ model: AppModel) async throws {
        model.faults.startScan(variant: model.settings.variant)
        #expect(model.faults.isScanning)
        try await expectEventually { !model.faults.isScanning }
    }

    private func clearing(_ ecu: EcuDefinition, _ model: AppModel) -> ClearModel {
        ClearModel(ecu: ecu, definition: model.library.definition, connection: model.connection, faults: model.faults)
    }

    @Test func clearsOneComputerAfterTheChecks() async throws {
        let model = try await AppModel.demo(.parked)
        try await scan(model)
        #expect(model.faults.problem == nil)
        #expect(model.faults.results.count == model.library.definition.ecus.count)
        #expect(model.hasAnswered(try #require(model.library.definition.ecu("bcm"))) == true)
        #expect(model.hasAnswered(try #require(model.library.definition.ecu("lbc2"))) == false)
        let before = model.faults.faultCount
        let faulty = try #require(model.faults.results.first { !$0.faults.isEmpty && $0.isClearable })

        let clear = clearing(faulty.ecu, model)
        #expect(clear.authorization == nil)
        await clear.check()
        guard case .checked(let preparation) = clear.step else {
            Issue.record("The checks did not end")
            return
        }
        #expect(!preparation.checks.isEmpty && preparation.checks.allSatisfy { $0.outcome == .passed })
        await clear.clear(try #require(clear.authorization))
        guard case .done(let result) = clear.step else {
            Issue.record("The clearing did not end")
            return
        }
        #expect(result.accepted)
        #expect(model.faults.results.first { $0.id == faulty.id }?.faults.isEmpty == true)
        #expect(model.faults.faultCount == before - faulty.faults.count, "The other computers keep their faults")
        #expect(model.faults.report?.faults.count == before, "The report stays what the scan found")
    }

    @Test(arguments: [DemoScenario.driving, .charging])
    func refusesToClear(scenario: DemoScenario) async throws {
        let model = try await AppModel.demo(scenario)
        let clear = clearing(try #require(model.library.definition.ecu("evc")), model)
        await clear.check()
        guard case .checked(let preparation) = clear.step else {
            Issue.record("The checks did not end")
            return
        }
        #expect(preparation.checks.contains { $0.outcome != .passed })
        #expect(clear.authorization == nil)
    }

    @Test(arguments: ["abs", "eps", "airbag"])
    func neverClearsTheSafetyComputers(id: String) async throws {
        let model = try await AppModel.demo(.parked)
        let ecu = try #require(model.library.definition.ecu(id))
        #expect(!FaultsModel.EcuResult(ecu: ecu, result: .none).isClearable)
        let clear = clearing(ecu, model)
        await clear.check()
        #expect(clear.authorization == nil)
        #expect(clear.problem != nil)
    }

    @Test func keepsTheLastScanWhenItIsStopped() async throws {
        let model = try await AppModel.demo(.parked)
        try await scan(model)
        let date = try #require(model.faults.report?.date)
        model.faults.startScan(variant: .ze33)
        model.faults.cancelScan()
        try await expectEventually { !model.faults.isScanning }
        #expect(model.faults.report?.date == date)
        #expect(model.faults.problem == nil)
    }

    @Test func saysWhenItCannotScan() async throws {
        let model = try AppModel.test()
        try await scan(model)
        #expect(model.faults.report == nil)
        #expect(model.faults.problem != nil)
    }

    @Test func readsTheDetailsOfAFault() async throws {
        let model = try await AppModel.demo(.parked)
        try await scan(model)
        let faults = model.faults.results.flatMap(\.faults)
        var known = 0
        for fault in faults { known += try await model.faults.details(of: fault).count }
        #expect(known > 0)
    }

    @Test func consoleOnlySendsReads() async throws {
        let model = try await AppModel.demo(.parked)
        let console = model.console
        let ecu = try #require(model.library.definition.ecu("evc"))
        for request in ["222002", "2E200200", "14FFFFFF", "ATRV", "ATSP0", "hello", ""] { await console.send(request, to: ecu) }
        let isAnswered = console.entries.map { entry in
            if case .reply = entry.outcome { true } else { false }
        }
        #expect(isAnswered == [true, false, false, true, false, false, false])
        #expect(console.entries.map { $0.ecu?.id } == ["evc", nil, nil, nil, nil, nil, nil])
        #expect(console.transcript.contains("> 22 20 02"))
        console.clear()
        #expect(console.entries.isEmpty)
    }
}
