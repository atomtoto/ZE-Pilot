import Foundation
import Testing
@testable import ZEPilotCore

@Suite(.timeLimit(.minutes(1))) struct RecordingTests {
    let start = Date(timeIntervalSince1970: 1_767_000_000)
    let writer = RecordingWriter(definition: .kangoo)

    private func withStore(_ body: (URL, RecordingStore) async throws -> Void) async throws {
        let directory = URL.temporaryDirectory.appending(path: "ZEPilotCoreTests-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        try await body(directory, RecordingStore(directory: directory, definition: .kangoo))
    }

    private func recording(_ values: [(elapsed: Double, speed: Double?, power: Double?)]) -> Recording {
        let columns = ["vehicle.speed", "derived.power"].map { RecordingColumn(id: $0, unit: nil) }
        return Recording(columns: columns, rows: values.map {
            .init(date: start.addingTimeInterval($0.elapsed), elapsed: $0.elapsed, values: [$0.speed, $0.power])
        })
    }

    // MARK: CSV

    @Test func hasTheAgreedColumns() {
        #expect(writer.columns.map(\.id) == [
            "battery.soc", "battery.voltage", "battery.current", "battery.energy", "battery.temperature",
            "vehicle.speed", "vehicle.range", "evc.odometer", "climate.outside", "lowVoltage.battery", "vehicle.odometer",
            "derived.power", "derived.cell.min", "derived.cell.max",
            "charge.mainsPower", "motor.torque", "motor.statorTemperature", "lbc.soc",
        ])
        #expect(writer.header.hasPrefix("time_iso8601,elapsed_s,battery.soc (%),battery.voltage (V),"))
        #expect(writer.header.hasSuffix(",lbc.soc (%)\r\n"))
    }

    @Test func writesOnlyCurrentValues() {
        let now = start.addingTimeInterval(61.5)
        let line = writer.line(at: now, since: start, readings: [
            "battery.soc": .sample("battery.soc", 71.52, at: now),
            "battery.voltage": .sample("battery.voltage", 380, at: now.addingTimeInterval(-11)),
            "battery.current": .sample("battery.current", -0.25, at: now),
            "battery.energy": .sample("battery.energy", 20, at: now, status: .invalid),
        ])
        #expect(line == "2025-12-29T09:21:01.500Z,61.5,71.52,,-0.25" + String(repeating: ",", count: 15) + "\r\n")
    }

    @Test(arguments: [(0.1 + 0.2, "0.3"), (-0.0000001, "0"), (100, "100"), (3.9125, "3.9125"), (-12.5, "-12.5")])
    func writesNumbers(_ value: Double, _ text: String) {
        #expect(CsvFormat.number(value) == text)
    }

    @Test func quotesWhatMustBe() {
        let fields = ["plain", "a,b", "say \"hi\"", "two\r\nlines", ""]
        let line = CsvFormat.line(fields)
        #expect(line == "plain,\"a,b\",\"say \"\"hi\"\"\",\"two\r\nlines\",\r\n")
        #expect(CsvFormat.rows(of: line) == [fields])
    }

    @Test func readsBackWhatItWrote() throws {
        let readings = ["battery.soc": Reading.sample("battery.soc", 71.52, at: start)]
        let text = writer.header + writer.line(at: start, since: start, readings: readings)
        let recording = try RecordingReader.read(text)
        #expect(recording.columns == writer.columns)
        #expect(recording.rows.count == 1)
        #expect(recording.rows[0].date == start)
        #expect(recording.series("battery.soc").map(\.value) == [71.52])
        #expect(recording.series("battery.voltage").isEmpty)
        #expect(recording.series("unknown").isEmpty)
    }

    @Test func dropsACutLine() throws {
        let line = writer.line(at: start, since: start, readings: [:])
        #expect(try RecordingReader.read(writer.header + line + line.dropLast(5)).rows.count == 1)
        #expect(throws: RecordingError.notARecording) { try RecordingReader.read("a,b\r\n1,2\r\n") }
        #expect(throws: RecordingError.notARecording) { try RecordingReader.read("") }
    }

    // MARK: Summary

    @Test func integratesTheSpeed() {
        let summary = RecordingSummary(recording((0...100).map { (Double($0), 36, nil) }))
        #expect(summary.duration == 100)
        #expect(abs(summary.distance! - 1) < 1e-9)
        #expect(summary.maxSpeed == 36)
        #expect(summary.energyUsed == nil && summary.maxPower == nil && summary.startSoc == nil)
    }

    @Test func splitsTheEnergyWhereThePowerChangesSign() {
        // From +10 to −10 kW in 2 s: one triangle of 5 kWs on each side.
        let summary = RecordingSummary(recording([(0, nil, 10), (2, nil, -10)]))
        #expect(abs(summary.energyUsed! - 5 / 3600) < 1e-12)
        #expect(abs(summary.energyRecovered! - 5 / 3600) < 1e-12)
        #expect(summary.maxPower == 10 && summary.minPower == -10)
    }

    /// "Not known" is not zero.
    @Test func integratesNothingFromLonelyValues() {
        #expect(RecordingSummary(recording([(0, 36, 10)])).distance == nil)
        let far = RecordingSummary(recording([(0, 36, 10), (6, 36, 10)]))
        #expect(far.distance == nil && far.energyUsed == nil && far.energyRecovered == nil)
        #expect(far.maxSpeed == 36)
    }

    @Test func doesNotFillGaps() {
        let summary = RecordingSummary(recording([(0, 36, nil), (5, 36, nil), (10.5, 36, nil), (11.5, 36, nil)]))
        #expect(abs(summary.distance! - 0.06) < 1e-9)
        // Empty fields shorter than a gap are joined.
        let short = RecordingSummary(recording([(0, 36, nil), (1, nil, nil), (2, 36, nil)]))
        #expect(abs(short.distance! - 0.02) < 1e-9)
    }

    // MARK: Store

    @Test func keepsRecordings() async throws {
        try await withStore { directory, store in
            #expect(try await store.list().isEmpty)
            let first = try await store.start(variant: .ze33, isDemo: true, at: start)
            await #expect(throws: RecordingError.alreadyRecording) {
                try await store.start(variant: .ze33, isDemo: true, at: start)
            }
            for tick in 0...40 {
                let now = start.addingTimeInterval(Double(tick) * 0.25)
                try await store.append(["battery.soc": .sample("battery.soc", 72 - Double(tick) / 40, at: now)], at: now)
            }
            #expect(try await store.list().isEmpty)
            let finished = try await store.finish()
            #expect(finished.id == first.id && finished.duration == 10 && finished.isDemo)
            #expect(finished.summary?.startSoc == 72 && finished.summary?.endSoc == 71)
            #expect(try await store.load(first.id).rows.map(\.elapsed) == (0...10).map(Double.init))
            await #expect(throws: RecordingError.notRecording) { try await store.finish() }
            await #expect(throws: RecordingError.notRecording) { try await store.append([:], at: start) }

            let second = try await store.start(variant: .ze22, isDemo: false, at: start.addingTimeInterval(100))
            try await store.finish()
            // Another store, as after a restart of the app.
            let reopened = RecordingStore(directory: directory, definition: .kangoo)
            #expect(try await reopened.list().map(\.id) == [second.id, first.id])
            #expect(try await reopened.rename(first.id, to: "  Home  ").name == "Home")
            #expect(try await reopened.list().last?.name == "Home")
            #expect(try await reopened.rename(first.id, to: " ").name == nil)
            try await reopened.delete(first.id)
            #expect(try await reopened.list().map(\.id) == [second.id])
            #expect(!FileManager.default.fileExists(atPath: store.csvURL(first.id).path))
            await #expect(throws: RecordingError.notFound(id: first.id)) { try await reopened.load(first.id) }
            await #expect(throws: RecordingError.notFound(id: first.id)) { try await reopened.rename(first.id, to: "x") }
        }
    }

    /// The timer may fire a little early, but nothing is written before the start.
    @Test func writesOneLineForEachSecond() async throws {
        try await withStore { _, store in
            let metadata = try await store.start(variant: .ze33, isDemo: true, at: start)
            for elapsed in [-0.5, 0, 0.95, 1.1, 1.9, 5] {
                try await store.append([:], at: start.addingTimeInterval(elapsed))
            }
            try await store.finish()
            #expect(try await store.load(metadata.id).rows.map(\.elapsed) == [0, 0.95, 1.9, 5])
        }
    }

    /// The app was killed while recording, in the middle of a line.
    @Test func recoversAfterACrash() async throws {
        try await withStore { directory, store in
            let metadata = try await store.start(variant: .ze33, isDemo: false, at: start)
            for second in 0..<20 {
                let now = start.addingTimeInterval(Double(second))
                try await store.append(["vehicle.speed": .sample("vehicle.speed", 36, at: now)], at: now)
            }
            let file = try FileHandle(forWritingTo: store.csvURL(metadata.id))
            let size = try file.seekToEnd()
            try file.truncate(atOffset: size - 4)
            try file.close()

            let recovered = try await RecordingStore(directory: directory, definition: .kangoo).list()
            #expect(recovered.map(\.id) == [metadata.id])
            #expect(recovered.first?.duration == 18)
            #expect(abs(recovered.first!.summary!.distance! - 0.18) < 1e-9)
        }
    }

    /// The recording is there, even if its summary cannot be saved.
    @Test func listsARecordingCutShortEvenWhenThePhoneIsFull() async throws {
        try await withStore { directory, store in
            let metadata = try await store.start(variant: .ze33, isDemo: false, at: start)
            for second in 0...10 {
                try await store.append([:], at: start.addingTimeInterval(Double(second)))
            }
            let files = FileManager.default
            // Nothing can be written in a folder that is read only.
            try files.setAttributes([.posixPermissions: 0o555], ofItemAtPath: directory.path)
            let reopened = RecordingStore(directory: directory, definition: .kangoo)
            let listed = try? await reopened.list()
            try files.setAttributes([.posixPermissions: 0o755], ofItemAtPath: directory.path)
            #expect(listed?.map(\.id) == [metadata.id])
            #expect(listed?.first?.duration == 10)
            #expect(try await reopened.list().map(\.duration) == [10])
        }
    }

    @Test func ignoresDamagedFiles() async throws {
        try await withStore { directory, store in
            let metadata = try await store.start(variant: .ze33, isDemo: false, at: start)
            try await store.finish()
            try Data("{".utf8).write(to: directory.appending(path: "damaged.json"))
            #expect(try await store.list().map(\.id) == [metadata.id])
        }
    }

    /// From the bytes of the van to the summary.
    @Test func recordsADrive() async throws {
        let directory = URL.temporaryDirectory.appending(path: "ZEPilotCoreTests-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        try await Harness.run(.ze33, .driving) { harness in
            let store = RecordingStore(directory: directory, definition: .kangoo)
            let probe = harness.monitor()
            await probe.monitor.setDemand(RecordingWriter(definition: .kangoo).demand)
            try await probe.run(for: 30)
            let first = harness.time.elapsed
            _ = try await store.start(variant: .ze33, isDemo: true, at: harness.time.now)
            for _ in 0..<120 {
                try await store.append(probe.monitor.readings, at: harness.time.now)
                try await probe.run(for: 1)
            }
            let summary = try #require(try await store.finish().summary)
            func distance(_ time: Double) -> Double {
                DemoModel(variant: .ze33, scenario: .driving, time: time, usableEnergy: 33).distance
            }
            let expected = distance(first + 119) - distance(first)
            #expect(abs(summary.distance! - expected) < expected * 0.05)
            #expect(summary.energyUsed! > 0.1 && summary.energyRecovered! >= 0)
            let recording = try await store.load(try #require(try await store.list().first).id)
            for column in recording.columns { #expect(!recording.series(column.id).isEmpty, "\(column.id)") }
        }
    }
}
