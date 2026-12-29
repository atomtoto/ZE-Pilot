import Foundation
import Testing
import ZEPilotCore
@testable import ZEPilot

struct BatteryTests {
    @Test func comparesTheCells() {
        let summary = CellSummary(
            count: 4, voltage: { [3.90, 3.95, 3.96, 3.99][$0 - 1] }, average: 3.95, lowest: 1, highest: 4
        )
        #expect(summary.readCount == 4)
        #expect(summary.lowest == 1)
        #expect(summary.highest == 4)
        #expect(abs((summary.deviation(of: summary.cells[0]) ?? 0) + 0.05) < 0.0001)
        #expect(abs(summary.scale - 0.05) < 0.0001)
    }

    @Test func doesNotCompareWithoutAnAverage() {
        let summary = CellSummary(count: 96, voltage: { $0 < 10 ? 3.9 : nil }, average: nil, lowest: nil, highest: nil)
        #expect(summary.readCount == 9)
        #expect(summary.deviation(of: summary.cells[0]) == nil)
        #expect(summary.scale == 0.01, "Even cells must not look uneven")
    }

    @Test func listsTheLastChargesNewestFirst() async throws {
        let model = try await AppModel.demo(.parked)
        model.connection.setDemand(SignalID.ChargeLog.all, for: UUID())
        let values = model.connection.values
        try await expectEventually { SignalID.ChargeLog.all.allSatisfy { values["\($0).10"].isCurrent && values["\($0).1"].isCurrent } }
        let charges = PastCharge.list(values: values, count: 10)
        #expect(charges.map(\.id) == (1...10).reversed())
        #expect(charges.dropLast().allSatisfy { ($0.distance ?? -1) >= 0 })
        #expect(charges.last?.distance == nil, "Nothing came before the oldest charge")
    }

    @Test func reportsWithoutTheNumberOfTheVan() async throws {
        let model = try await AppModel.demo(.parked)
        model.connection.setDemand(Set(model.library.signals(in: .battery).map(\.id)).union([SignalID.vin]), for: UUID())
        let vin = model.connection.values[SignalID.vin]
        try await expectEventually { vin.isCurrent && model.connection.values["cell.96"].isCurrent }
        let formatter = ValueFormatter()
        let number = try #require(vin.text)
        let text = BatteryReport(model: model, formatter: formatter, includesVin: false).text
        #expect(!text.contains(number))
        #expect(BatteryReport(model: model, formatter: formatter, includesVin: true).text.contains(number))
        #expect(text.contains("Kangoo Z.E. 33"))
        #expect(text.contains("cell,voltage_V\n1,"))
        let last = try #require(text.split(separator: "\n").last)
        #expect(last.wholeMatch(of: /96,\d\.\d{3}/) != nil, "A point in every language")
        let soc = try #require(model.library.signal(SignalID.soc))
        #expect(text.contains(soc.name.local))
    }
}
