import Foundation
import Testing
import ZEPilotCore
@testable import ZEPilot

struct ConnectionTests {
    @Test func readsTheDemoVan() async throws {
        let model = try await AppModel.demo(.driving)
        let connection = model.connection
        #expect(connection.isDemo)
        #expect(model.settings.lastAdapter == nil, "The demo is not an adapter to come back to")
        try await expectEventually { connection.values[SignalID.speed].isCurrent && connection.values[SignalID.soc].isCurrent }
        #expect(connection.activity == .driving)
        #expect(connection.energyAdded == nil)
        #expect(connection.answeredEcus.contains("evc"))
        try await expectEventually { connection.isVanKnown }
        #expect(connection.values[SignalID.speed].history.count > 3)
    }

    @Test func countsTheEnergyOfACharge() async throws {
        let model = try await AppModel.demo(.charging)
        try await expectEventually { (model.connection.energyAdded ?? 0) > 0.01 }
        #expect(model.connection.activity == .charging)
    }

    @Test func showsNothingOnceDisconnected() async throws {
        let model = try await AppModel.demo(.driving)
        let speed = model.connection.values[SignalID.speed]
        try await expectEventually { speed.isCurrent }
        model.connection.disconnect()
        #expect(!speed.isCurrent)
        #expect(speed.absence == .notConnected)
        #expect(model.connection.state == .disconnected)
        #expect(model.connection.activity == .unknown)
        #expect(!model.connection.isDemo)
        // Nothing that was still on its way may come back.
        try await Task.sleep(for: .milliseconds(300))
        #expect(!speed.isCurrent)
    }

    @Test func asksOnlyForWhatIsOnScreen() async throws {
        let model = try await AppModel.demo(.parked)
        let connection = model.connection
        let cell = connection.values["cell.1"]
        try await expectEventually { connection.isVanKnown }
        #expect(!cell.hasAnswered)
        let screen = UUID(), other = UUID()
        connection.setDemand([SignalID.cell], for: screen)
        connection.setDemand([SignalID.module], for: other)
        #expect(connection.demand == [SignalID.cell, SignalID.module])
        try await expectEventually { cell.isCurrent }
        #expect(connection.layouts["lbc"] == .known("lbc.lg"))
        connection.setDemand(nil, for: screen)
        #expect(connection.demand == [SignalID.module])
        try await expectEventually { !cell.isCurrent }
        #expect(cell.absence == .old)
    }

    @Test func leavesASleepingVanAlone() async throws {
        let model = try AppModel.test()
        model.connect(to: .demo(.asleep))
        try await expectEventually { model.connection.state == .vehicleAsleep }
        try await expectEventually { model.connection.adapterInfo != nil }
        #expect(!model.connection.values[SignalID.soc].isCurrent)
        #expect(!model.needsScreen)
        await #expect(throws: (any Error).self) {
            try await model.connection.exclusive { try await $0.request(model.library.definition.ecus[0], [0x22, 0x20, 0x02]) }
        }
    }

    @Test func stopsReadingInTheBackground() async throws {
        let model = try await AppModel.demo(.driving)
        let speed = model.connection.values[SignalID.speed]
        try await expectEventually { speed.isCurrent }
        model.didEnterBackground()
        #expect(model.connection.isPaused)
        await #expect(throws: SessionError.disconnected) { try await model.connection.exclusive { await $0.info } }
        try await expectEventually { !speed.isCurrent }
        let last = speed.date
        try await Task.sleep(for: .milliseconds(500))
        #expect(speed.date == last)
        model.willEnterForeground()
        try await expectEventually { speed.isCurrent }
    }

    @Test func changesTheVanOfTheDemo() async throws {
        let model = try await AppModel.demo(.parked)
        model.connection.setDemand([SignalID.cell], for: UUID())
        try await expectEventually { model.connection.layouts["lbc"] == .known("lbc.lg") }
        model.settings.variant = .ze22
        model.variantDidChange()
        try await expectEventually { model.connection.isConnected && model.connection.layouts["lbc"] != nil }
        #expect(model.connection.layouts["lbc"] != .known("lbc.lg"))
        #expect(model.batteryTypeName != nil)
    }

    @Test func connectsByItselfOnlyWhenAsked() throws {
        let model = try AppModel.test()
        model.connectAutomatically()
        #expect(!model.connection.hasSession, "No adapter is known yet")
        // An address reserved for documentation: nothing answers there.
        model.settings.lastAdapter = .wifi(host: "192.0.2.1", port: 35000)
        model.connectAutomatically()
        #expect(!model.connection.hasSession, "The welcome comes first")
        model.settings.hasSeenWelcome = true
        model.settings.connectsAutomatically = false
        model.connectAutomatically()
        #expect(!model.connection.hasSession)
        model.settings.connectsAutomatically = true
        model.connectAutomatically()
        #expect(model.connection.hasSession)
        model.connection.disconnect()
    }

    @Test func keepsTheScreenOn() async throws {
        let model = try await AppModel.demo(.parked)
        #expect(model.needsScreen)
        model.settings.keepsScreenOn = false
        #expect(!model.needsScreen)
        await model.startRecording()
        #expect(model.needsScreen)
        await model.stopRecording()
        #expect(!model.needsScreen)
    }
}

struct RecorderTests {
    @Test func recordsADrive() async throws {
        let model = try await AppModel.demo(.driving)
        try await expectEventually { model.connection.values[SignalID.power].isCurrent }
        await model.startRecording()
        let id = try #require(model.recorder.current?.id)
        #expect(model.connection.demand.isSuperset(of: model.recorder.demand))
        // Twenty seconds for the van.
        try await Task.sleep(for: .seconds(1))
        await model.stopRecording()
        #expect(!model.recorder.isRecording)
        #expect(model.connection.demand.isEmpty)
        #expect(model.recorder.errorMessage == nil)

        let recording = try #require(model.recorder.recordings.first)
        #expect(recording.id == id)
        #expect(recording.isDemo)
        #expect(recording.duration > 10)
        #expect(!recording.wasCharging)
        let charts = RecordingChart.all(in: try await model.recorder.load(id))
        #expect(charts.map(\.id) == [SignalID.soc, SignalID.power, SignalID.speed, SignalID.batteryTemperature])

        await model.recorder.rename(id, to: "Market")
        #expect(model.recorder.recordings.first?.title == "Market")
        await model.recorder.delete(id)
        #expect(model.recorder.recordings.isEmpty)
    }

    @Test func finishesWhenTheConnectionEnds() async throws {
        let model = try await AppModel.demo(.parked)
        await model.startRecording()
        #expect(model.recorder.isRecording)
        model.connection.disconnect()
        try await expectEventually { !model.recorder.isRecording && model.recorder.recordings.count == 1 }
    }

    @Test func needsAConnection() async throws {
        let model = try AppModel.test()
        await model.startRecording()
        #expect(!model.recorder.isRecording)
    }
}
