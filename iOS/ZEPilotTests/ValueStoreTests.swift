import Foundation
import Testing
@testable import ZEPilot
@testable import ZEPilotCore

struct ValueStoreTests {
    private let start = Date(timeIntervalSinceReferenceDate: 0)

    private func reading(
        _ value: Double?, at seconds: TimeInterval, status: Reading.Status = .valid, lifetime: TimeInterval = 5
    ) -> Reading {
        Reading(
            signalId: "vehicle.speed", value: value, text: nil, raw: [0x01], date: start + seconds, status: status, lifetime: lifetime
        )
    }

    @Test func withdrawsAnOldValue() {
        let store = ValueStore(id: "vehicle.speed")
        #expect(store.absence == .notConnected)
        store.update(reading(50, at: 0), at: start)
        #expect(store.value == 50)
        store.expire(at: start + 4)
        #expect(store.value == 50)
        store.expire(at: start + 6)
        #expect(store.value == nil)
        #expect(store.absence == .old)
        #expect(store.hasAnswered)
        #expect(store.date == start)
    }

    @Test(arguments: [(Reading.Status.invalid, ValueAbsence.invalid), (.unsupported, .unsupported)])
    func saysWhyThereIsNoValue(status: Reading.Status, absence: ValueAbsence) {
        let store = ValueStore(id: "vehicle.speed")
        store.update(reading(50, at: 0), at: start)
        store.update(reading(nil, at: 1, status: status), at: start + 1)
        #expect(!store.isCurrent)
        #expect(store.absence == absence)
    }

    @Test func neverShowsAReadingThatArrivesTooLate() {
        let store = ValueStore(id: "vehicle.speed")
        store.update(reading(50, at: 0), at: start + 20)
        #expect(!store.isCurrent)
        #expect(store.absence == .old)
        #expect(store.history.isEmpty)
    }

    @Test func cutsTheChartWhereValuesAreMissing() {
        let store = ValueStore(id: "vehicle.speed")
        for second in [0.0, 1, 2, 20, 21] { store.update(reading(second, at: second), at: start + second) }
        #expect(store.history.map(\.run) == [0, 0, 0, 1, 1])
        store.update(reading(nil, at: 22, status: .invalid), at: start + 22)
        store.update(reading(23, at: 23), at: start + 23)
        #expect(store.history.last?.run == 2)
    }

    @Test func keepsTenMinutes() {
        let store = ValueStore(id: "vehicle.speed")
        for second in stride(from: 0.0, through: 900, by: 3) { store.update(reading(second, at: second), at: start + second) }
        #expect(store.history.first?.date == start + 300)
        #expect(store.history.last?.date == start + 900)
    }

    @Test func forgetsTheVanWhenItDisconnects() {
        let board = ValueBoard()
        board.start()
        #expect(board["vehicle.speed"].absence == .notRead)
        board.apply([reading(50, at: 0)], at: start)
        #expect(board["vehicle.speed"].value == 50)
        board.stop()
        #expect(board["vehicle.speed"].value == nil)
        #expect(board["vehicle.speed"].absence == .notConnected)
        #expect(board.readings.isEmpty)
        #expect(board["battery.soc"].absence == .notConnected)
        board.start()
        #expect(board["vehicle.speed"].history.isEmpty)
    }
}

struct ChargeMeterTests {
    private let start = Date(timeIntervalSinceReferenceDate: 0)

    @Test func addsWhatGoesIn() throws {
        var meter = ChargeMeter()
        #expect(meter.energy == nil)
        for second in stride(from: 0.0, through: 3600, by: 2) { meter.add(power: -7, at: start + second, isCharging: true) }
        #expect(abs(try #require(meter.energy) - 7) < 0.001)
    }

    @Test func inventsNothingOverAGap() {
        var meter = ChargeMeter()
        meter.add(power: -7, at: start, isCharging: true)
        meter.add(power: -7, at: start + 600, isCharging: true)
        #expect(meter.energy == nil)
    }

    @Test func ignoresDriving() {
        var meter = ChargeMeter()
        meter.add(power: -20, at: start, isCharging: false)
        meter.add(power: -20, at: start + 1, isCharging: false)
        #expect(meter.energy == nil)
    }
}
