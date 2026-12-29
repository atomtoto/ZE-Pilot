import Foundation
import Testing
@testable import ZEPilotCore

@Suite(.timeLimit(.minutes(1))) struct VehicleMonitorTests {
    // MARK: Connecting

    @Test func connectsStepByStep() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            try await probe.run(for: 5)
            let states = await probe.states
            #expect(states.prefix(3) == [
                .connecting(.opening), .connecting(.identifyingAdapter), .connecting(.lookingForVan),
            ])
            #expect(states.count == 4)
            #expect(await probe.isConnected)
            #expect(await probe.answered == ["evc", "lbc", "cluster"])
            #expect(await probe.value("battery.soc") == 72)
        }
    }

    /// Nothing may be asked before the van was heard.
    @Test func listensBeforeAsking() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            try await probe.run(for: 2)
            let sent = probe.monitor.log.sent
            let listening = try #require(sent.firstIndex(of: "ATMA"))
            let question = try #require(sent.firstIndex { $0.first?.isNumber == true })
            #expect(listening < question)
        }
    }

    @Test func reportsAnAdapterThatCannotBeUsed() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATSP6"]
        try await Harness.run(quirks: quirks) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 60)
            #expect(await probe.states.last == .failed(.adapterUnsupported(command: "ATSP6")))
            #expect(await probe.sent.count { $0 == "ATZ" } == 1)
        }
    }

    @Test func reportsASilentAdapter() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock, interruption: .silence) { _, _ in .silence }
            let monitor = VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock)
            let probe = MonitorProbe(monitor: monitor, time: time)
            try await probe.run(for: 60)
            #expect(await probe.states.last == .failed(.adapterSilent))
        }
    }

    // MARK: A sleeping van

    @Test func neverAsksASleepingVan() async throws {
        try await Harness.run(.ze33, .asleep) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 300)
            let log = probe.monitor.log
            #expect(await probe.states.last == .vehicleAsleep)
            #expect(await probe.vehicleRequests.isEmpty)
            let checks = log.times(of: "ATMA")
            #expect(checks.count == 27)
            #expect(zip(checks, checks.dropFirst()).allSatisfy { abs($1 - $0 - 11.5) < 0.01 })
        }
    }

    @Test func startsWhenTheVanWakesUp() async throws {
        try await Harness.run(.ze33, .asleep) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 60)
            await harness.adapter.change(to: .driving)
            try await probe.run(for: 15)
            #expect(await probe.isConnected)
            #expect(await (probe.value("vehicle.speed") ?? 0) > 0)
        }
    }

    @Test func stopsWhenTheVanFallsAsleep() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            try await probe.run(for: 30)
            await harness.adapter.change(to: .asleep)
            let start = harness.time.elapsed
            try await probe.run(for: 60)
            #expect(await probe.states.last == .vehicleAsleep)
            let log = probe.monitor.log
            let late = log.entries.filter { entry in
                entry.direction == .sent && entry.text.first?.isNumber == true
                    && entry.date.timeIntervalSince(VirtualTime.start) > start + 15
            }
            #expect(late.isEmpty)
            // What was read before is not shown as current.
            #expect(await probe.value("vehicle.speed") == nil)
            #expect(await probe.monitor.readings["vehicle.speed"]?.value == 0)
        }
    }

    /// The adapter sleeps too: its first answer after each pause is its greeting.
    @Test func neverAsksASleepingVanWhenTheAdapterRestarts() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                command == "ATMA" ? .line("ELM327 v1.5") : ScriptedTransport.ordinary(command)
            }
            let probe = MonitorProbe(
                monitor: VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock), time: time
            )
            try await probe.run(for: 60)
            #expect(await probe.states.last == .vehicleAsleep)
            let log = probe.monitor.log
            #expect(await probe.vehicleRequests.isEmpty)
            // Twice each time, every ten seconds.
            #expect((10...14).contains(log.times(of: "ATMA").count))
        }
    }

    /// An adapter that restarts at every request must not be asked again without end.
    @Test func sparesAnAdapterThatKeepsRestarting() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock, interruption: .line("STOPPED")) { command, _ in
                switch command {
                case "ATMA": .line("6540000008C2D000000")
                case _ where command.first?.isNumber == true: .line("ELM327 v1.5")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let probe = MonitorProbe(
                monitor: VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock), time: time
            )
            try await probe.run(for: 300)
            #expect(await probe.isConnected)
            // Three tries for each computer, then less and less often.
            #expect((9...60).contains(await probe.vehicleRequests.count))
        }
    }

    /// A damaged answer is still an answer: the van is not asleep.
    @Test func hearsTheVanInDamagedAnswers() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                switch command {
                case "ATMA": .line("6540000008C2D000000")
                case _ where command.first?.isNumber == true: .line("BUFFER FULL")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let probe = MonitorProbe(
                monitor: VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock), time: time
            )
            try await probe.run(for: 60)
            #expect(await probe.isConnected)
            #expect(await probe.answered.contains("evc"))
            // Only what was heard: no damaged answer becomes a value.
            let heard = Set(VehicleDefinition.kangoo.broadcasts.flatMap(\.signals).flatMap(\.readingIds))
            let known = await Set(probe.monitor.readings.keys)
            #expect(!known.isEmpty && known.isSubset(of: heard))
            // The van is not looked for again.
            #expect(await probe.sent.count { $0 == "ATAR" } == 1)
            #expect(await !probe.states.contains(.vehicleAsleep))
        }
    }

    /// The owner opens the console while the van sleeps: the adapter answers, the van is left alone.
    @Test func lendsTheSessionOfASleepingVanWithoutItsNetwork() async throws {
        try await Harness.run(.ze33, .asleep) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 5)
            #expect(await probe.states.last == .vehicleAsleep)
            let evc = harness.definition[ecu: "evc"]
            await #expect(throws: SessionError.vehicleAsleep) {
                try await probe.monitor.exclusive { try await $0.request(evc, bytes("222002")) }
            }
            #expect(try await probe.monitor.exclusive { try await $0.readVoltage() } == 12.6)
            #expect(await probe.vehicleRequests.isEmpty)
            // It is listened to first, so a van that just woke up can be asked at once.
            await harness.adapter.change(to: .parked)
            let reply = try await probe.monitor.exclusive { try await $0.request(evc, bytes("222002")) }
            #expect(reply == .positive([0x0E, 0x10]))
            try await probe.run(for: 1)
            #expect(await probe.isConnected)
        }
    }

    /// The van can fall asleep while the app is in the background.
    @Test func listensBeforeLendingThePausedSession() async throws {
        try await Harness.run(.ze33, .parked) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 10)
            await probe.monitor.pause()
            await harness.adapter.change(to: .asleep)
            let count = await probe.vehicleRequests.count
            let evc = harness.definition[ecu: "evc"]
            await #expect(throws: SessionError.vehicleAsleep) {
                try await probe.monitor.exclusive { try await $0.request(evc, bytes("222002")) }
            }
            #expect(await probe.vehicleRequests.count == count)
        }
    }

    /// Without listening, one question every 30 seconds is the only way to know.
    @Test func asksRarelyWhenItCannotListen() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATMA"]
        try await Harness.run(.ze33, .asleep, quirks: quirks) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 300)
            #expect(await probe.states.last == .vehicleAsleep)
            #expect(await probe.vehicleRequests == Array(repeating: "03222002", count: 10))
            await harness.adapter.change(to: .parked)
            try await probe.run(for: 35)
            #expect(await probe.isConnected)
        }
    }

    // MARK: Values

    @Test(arguments: DemoScenario.allCases, VehicleVariant.allCases)
    func knowsWhatTheVanDoes(_ scenario: DemoScenario, _ variant: VehicleVariant) async throws {
        try await Harness.run(variant, scenario) { harness in
            let probe = harness.monitor(variant)
            try await probe.run(for: 40)
            let activity = await VehicleActivity(readings: probe.monitor.readings, at: harness.time.now)
            #expect(activity == [.parked: .ready, .driving: .driving, .charging: .charging, .asleep: .unknown][scenario])
        }
    }

    @Test func publishesCalculatedValuesWithTheirInputs() async throws {
        try await Harness.run(.ze22, .driving) { harness in
            let probe = harness.monitor(.ze22)
            await probe.monitor.setDemand(["derived.cell.delta", "derived.power"])
            try await probe.run(for: 20)
            #expect(await probe.value("derived.cell.count") == 96)
            #expect(await probe.value("derived.cell.minIndex") == 37)
            let readings = await probe.monitor.readings
            let power = try #require(readings["derived.power"])
            let inputs = [readings["battery.voltage"], readings["battery.current"]].compactMap { $0?.date }
            #expect(power.date == inputs.min())
            #expect(await probe.batches.contains { $0.contains { $0.signalId == "derived.power" } && $0.count > 1 })
        }
    }

    @Test func followsTheDemand() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            try await probe.run(for: 10)
            #expect(await probe.monitor.readings["door.back"] == nil)
            await probe.monitor.setDemand(["door.back"])
            try await probe.run(for: 2)
            #expect(await probe.value("door.back") != nil)
            await probe.monitor.setDemand([])
            let start = await probe.vehicleRequests.count { $0.contains("22FD02") }
            #expect(start > 0)
            try await probe.run(for: 30)
            #expect(await probe.vehicleRequests.count { $0.contains("22FD02") } == start)
        }
    }

    @Test func detectsTheLayouts() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            await probe.monitor.setDemand(["motor.torque", "charger.outputPower", "lbc.current"])
            try await probe.run(for: 10)
            #expect(await probe.layouts == ["lbc": "lbc.lg", "bcb": "bcb.7kw", "peb": "peb.inv"])
        }
    }

    /// The battery computer answers like none of the known ones.
    @Test func skipsAnUnknownLayout() async throws {
        let definition = try VehicleDefinition.kangoo(replacing: [
            "\"AE0\"": "\"XY9\"", "\"minimumLength\": 60": "\"minimumLength\": 200",
        ])
        try await Harness.run { harness in
            let probe = harness.monitor(definition: definition)
            await probe.monitor.setDemand(["lbc.current", "cell"])
            try await probe.run(for: 20)
            #expect(await probe.layouts["lbc"] == .some(nil))
            #expect(await !probe.vehicleRequests.contains { $0.contains("2101") })
            #expect(await probe.value("cell.1") != nil)
        }
    }

    /// Busy for a moment is not a version: it is asked again, less and less often.
    @Test func doesNotConcludeFromABusyComputer() async throws {
        try await Harness.run { harness in
            let transport = InterceptingTransport(
                harness.adapter, clock: harness.time.clock, replies: ["022180": "7BB037F2121AAAAAAAA"]
            )
            let probe = MonitorProbe(monitor: VehicleMonitor(
                transport: transport, definition: .kangoo, variant: .ze33, clock: harness.time.clock
            ), time: harness.time)
            try await probe.run(for: 120)
            #expect(await probe.layouts["lbc"] == nil)
            #expect(await probe.isConnected)
            #expect((4...10).contains(await probe.sent.count { $0 == "022180" }))
        }
    }

    /// The length of an answer tells its layout: another one must not leave the old value on screen.
    @Test(arguments: ["7EC0462200311AAAAAA", "7EC037F2222AAAAAAAA"])
    func showsNoValueWithoutAUsableAnswer(_ answer: String) async throws {
        try await Harness.run(.ze33, .driving) { harness in
            let transport = InterceptingTransport(
                harness.adapter, clock: harness.time.clock, replies: ["03222003": answer, "032220031": answer]
            )
            let probe = MonitorProbe(monitor: VehicleMonitor(
                transport: transport, definition: .kangoo, variant: .ze33, clock: harness.time.clock
            ), time: harness.time)
            try await probe.run(for: 10)
            let speed = try #require(await probe.monitor.readings["vehicle.speed"])
            #expect(speed.status == .invalid && speed.value == nil)
            #expect(await VehicleActivity(readings: probe.monitor.readings, at: harness.time.now) != .driving)
        }
    }

    /// The power must not stay on screen when the voltage it comes from is no longer known.
    @Test func withdrawsACalculatedValueAtOnce() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                switch command {
                case "ATMA": .line("6540000008C2D000000")
                // 360 V, then the raw value that means "not available".
                case "03223203", "032232031": .line(time.elapsed < 20 ? "7EC0562320302D0AAAA" : "7EC056232030000AAAA")
                case "03223204", "032232041": .line("7EC056232047FD8AAAA")
                case _ where command.first?.isNumber == true: .line("7EC037F2231AAAAAAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let probe = MonitorProbe(
                monitor: VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock), time: time
            )
            try await probe.run(for: 19)
            #expect(await probe.value("derived.power") == 3.6)
            try await probe.run(for: 4)
            let power = try #require(await probe.monitor.readings["derived.power"])
            #expect(power.status == .invalid && power.value == nil)
            #expect(await probe.batches.contains { $0.contains(power) })
        }
    }

    @Test func asksOnceForWhatIsNotSupported() async throws {
        let definition = try VehicleDefinition.kangoo(replacing: ["\"222001\"": "\"222FFF\""])
        try await Harness.run { harness in
            let probe = harness.monitor(definition: definition)
            try await probe.run(for: 100)
            #expect(await probe.monitor.readings["battery.temperature"]?.status == .unsupported)
            #expect(await probe.vehicleRequests.count { $0.contains("222FFF") } == 1)
        }
    }

    // MARK: Controls

    @Test func sendsNothingWhilePaused() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.latency = 0.02
        try await Harness.run(quirks: quirks) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 10)
            await probe.monitor.pause()
            let last = probe.monitor.log.entries.last
            try await probe.run(for: 600)
            #expect(last != nil && probe.monitor.log.entries.last == last)
            await probe.monitor.resume()
            try await probe.run(for: 5)
            #expect(await probe.value("vehicle.speed") == 0)
            // The van may have fallen asleep: listen first.
            let sent = probe.monitor.log.entries.filter {
                $0.direction == .sent && $0.date.timeIntervalSince(VirtualTime.start) >= 610
            }
            #expect(sent.first?.text == "ATAR")
        }
    }

    @Test func sendsNothingAfterAPauseWhileTheSessionIsLent() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            try await probe.run(for: 10)
            let time = harness.time
            let loan = Task(executorPreference: time) { try await probe.monitor.exclusive { _ in try await time.sleep(5) } }
            try await probe.run(for: 1)
            let pause = Task(executorPreference: time) { await probe.monitor.pause() }
            try await probe.run(for: 1)
            // From here on, even while the pause waits for the end of the loan.
            let last = probe.monitor.log.entries.last
            try await loan.value
            await pause.value
            try await probe.run(for: 60)
            #expect(last != nil && probe.monitor.log.entries.last == last)
        }
    }

    @Test func lendsTheSession() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.latency = 0.02
        try await Harness.run(quirks: quirks) { harness in
            let probe = harness.monitor()
            await #expect(throws: SessionError.disconnected) { try await probe.monitor.exclusive { _ in } }
            try await probe.run(for: 10)
            let time = harness.time
            let sent = try await probe.monitor.exclusive { session in
                let start = session.log.sent.count
                try await time.sleep(20)
                _ = try await session.request(VehicleDefinition.kangoo[ecu: "hvac"], bytes("2180"))
                return Array(session.log.sent.dropFirst(start))
            }
            #expect(sent.last == "022180")
            #expect(sent.count == 4)
            try await probe.run(for: 5)
            #expect(await probe.value("vehicle.speed") == 0)
        }
    }

    @Test func stopsForGood() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            try await probe.run(for: 10)
            await probe.monitor.stop()
            let last = probe.monitor.log.entries.last
            try await probe.run(for: 60)
            #expect(await probe.states.last == .disconnected)
            #expect(await probe.isFinished)
            #expect(last != nil && probe.monitor.log.entries.last == last)
        }
    }

    /// The owner is still reading a question when the app disconnects.
    @Test func stopsWhileTheSessionIsLent() async throws {
        try await Harness.run { harness in
            let probe = harness.monitor()
            try await probe.run(for: 10)
            let time = harness.time
            let loan = Task(executorPreference: time) {
                try await probe.monitor.exclusive { session in
                    try await time.sleep(100)
                    return try await session.readVoltage()
                }
            }
            try await probe.run(for: 1)
            let start = time.elapsed
            await probe.monitor.stop()
            #expect(time.elapsed == start)
            #expect(await probe.monitor.state == .disconnected)
            await #expect(throws: SessionError.disconnected) { try await loan.value }
        }
    }

    /// A caller that was about to use the session must not put "connected" back on screen.
    @Test func staysDisconnectedWhateverIsUnderWay() async throws {
        for delay in stride(from: 0, through: 2, by: 0.1) {
            try await Harness.run(.ze33, .asleep) { harness in
                let probe = harness.monitor()
                try await probe.run(for: 5)
                await harness.adapter.change(to: .parked)
                let loan = Task(executorPreference: harness.time) {
                    try await probe.monitor.exclusive { try await $0.readVoltage() }
                }
                try await probe.run(for: delay)
                await probe.monitor.stop()
                _ = try? await loan.value
                #expect(await probe.monitor.state == .disconnected)
                #expect(await probe.states.last == .disconnected)
            }
        }
    }

    @Test func stopsWhileConnecting() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock, interruption: .silence) { _, _ in .silence }
            let monitor = VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock)
            let probe = MonitorProbe(monitor: monitor, time: time)
            try await probe.run(for: 1)
            await monitor.stop()
            #expect(time.elapsed == 1)
            #expect(await monitor.state == .disconnected)
        }
    }

    // MARK: A lost link

    @Test func reconnects() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.disconnectAfter = 60
        try await Harness.run(quirks: quirks) { harness in
            let probe = harness.monitor()
            try await probe.run(for: 30)
            let states = await probe.states
            let lost = try #require(states.firstIndex(of: .reconnecting(attempt: 1)))
            #expect(states[lost...].contains { if case .connected = $0 { true } else { false } })
            // Each time the van is heard, the count of attempts starts again.
            #expect(!states.contains(.reconnecting(attempt: 2)))
            #expect(!states.dropFirst(lost).contains(.connecting(.opening)))
        }
    }

    /// It did open: that is not the same problem as an adapter that cannot be reached.
    @Test func reportsALinkLostDuringTheFirstConnection() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                command == "ATH1" ? .hangUp : ScriptedTransport.ordinary(command)
            }
            let probe = MonitorProbe(
                monitor: VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock), time: time
            )
            try await probe.run(for: 10)
            #expect(await probe.states.last == .failed(.lost))
        }
    }

    /// The link takes no more bytes, and does not say so.
    @Test func reconnectsWhenTheLinkIsStuck() async throws {
        try await VirtualTime.run { time in
            let transport = StuckTransport(ScriptedTransport(clock: time.clock) { command, _ in
                switch command {
                case "ATMA": .line("6540000008C2D000000")
                case _ where command.first?.isNumber == true: .line("NO DATA")
                default: ScriptedTransport.ordinary(command)
                }
            })
            let probe = MonitorProbe(
                monitor: VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: time.clock), time: time
            )
            try await probe.run(for: 10)
            #expect(await probe.isConnected)
            await transport.getStuck()
            try await probe.run(for: 180)
            #expect(await probe.states.contains(.reconnecting(attempt: 1)))
            #expect(await probe.states.last == .failed(.lost))
        }
    }

    @Test func givesUpReconnecting() async throws {
        try await Harness.run { harness in
            let transport = FragileTransport(harness.adapter)
            let monitor = VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: harness.time.clock)
            let probe = MonitorProbe(monitor: monitor, time: harness.time)
            try await probe.run(for: 10)
            await transport.breakForGood()
            try await probe.run(for: 180)
            // About two minutes, the time to come back within reach.
            #expect(await probe.states.suffix(9) == (1...8).map { .reconnecting(attempt: $0) } + [.failed(.lost)])
        }
    }

    @Test func reportsATransportThatDoesNotOpen() async throws {
        try await Harness.run { harness in
            let transport = FragileTransport(harness.adapter)
            await transport.breakForGood()
            let monitor = VehicleMonitor(transport: transport, definition: .kangoo, variant: .ze33, clock: harness.time.clock)
            let probe = MonitorProbe(monitor: monitor, time: harness.time)
            try await probe.run(for: 10)
            guard case .failed(.transport(let message)) = await probe.states.last else {
                Issue.record("expected a failure")
                return
            }
            #expect(message == "out of range")
        }
    }
}

/// An adapter that goes out of range.
private actor FragileTransport: AdapterTransport {
    struct OutOfRange: LocalizedError {
        var errorDescription: String? { "out of range" }
    }

    nonisolated let label = "Fragile"
    private let adapter: SimulatedAdapter
    private var isBroken = false

    init(_ adapter: SimulatedAdapter) { self.adapter = adapter }

    var incoming: AsyncStream<[UInt8]> { get async { await adapter.incoming } }

    func open() async throws {
        if isBroken { throw OutOfRange() }
        await adapter.open()
    }

    func write(_ bytes: [UInt8]) async throws { try await adapter.write(bytes) }
    func close() async { await adapter.close() }

    func breakForGood() async {
        isBroken = true
        await adapter.close()
    }
}
