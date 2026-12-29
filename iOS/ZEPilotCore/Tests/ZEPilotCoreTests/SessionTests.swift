import Foundation
import Testing
@testable import ZEPilotCore

@Suite(.timeLimit(.minutes(1))) struct SessionTests {
    static let setUp = [
        "ATZ", "ATE0", "ATL0", "ATS0", "ATH1", "ATAL", "ATCAF0", "ATAT1", "ATST32", "ATSP6",
        "ATI", "AT@1", "STI", "STDI", "ATRV",
    ]

    // MARK: Setting up

    @Test func initializes() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            #expect(harness.sent == Self.setUp)
            let info = await harness.session.info
            #expect(info.elmVersion == "ELM327 v2.3")
            #expect(info.deviceDescription == "ZE Pilot demo adapter")
            #expect(info.stn == nil)
            #expect(info.voltage == 14.2)
            #expect(info.refusedCommands == ["STI", "STDI"])
            #expect(!info.addsLengthByte && info.supportsMonitoring && info.supportsFlowControlSetup)
        }
    }

    @Test(arguments: ["ATS0", "ATAL", "ATAT1", "ATST32", "AT@1", "ATRV"])
    func acceptsRefusalOfOptionalCommand(_ command: String) async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = [command]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            #expect(await harness.session.info.refusedCommands.contains(command))
            #expect(try await harness.request("evc", "222002") == .positive([0x0E, 0x10]))
        }
    }

    @Test(arguments: ["ATE0", "ATL0", "ATH1", "ATSP6", "ATI"])
    func reportsRefusalOfRequiredCommand(_ command: String) async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = [command]
        try await Harness.run(quirks: quirks) { harness in
            await #expect(throws: SessionError.adapterUnsupported(command: command)) { try await harness.connect() }
        }
    }

    @Test func usesWarmStartWhenResetIsRefused() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATZ"]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            #expect(harness.sent.prefix(3) == ["ATZ", "ATWS", "ATE0"])
        }
    }

    @Test func usesWarmStartWhenResetTimesOut() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock, interruption: .line("STOPPED")) { command, _ in
                command == "ATZ" ? .silence : ScriptedTransport.ordinary(command)
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            try await session.initialize()
            #expect(await transport.received.prefix(4) == ["ATZ", " ", "ATWS", "ATE0"])
            #expect(time.elapsed == 5)
        }
    }

    @Test func reportsSilentAdapter() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock, interruption: .silence) { _, _ in .silence }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            await #expect(throws: SessionError.adapterSilent) { try await session.initialize() }
        }
    }

    /// The app was killed while listening: the adapter still writes frames when it comes back.
    @Test func recoversFromAnInterruptedListening() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, count in
                switch command {
                case "ATZ": .text("STOPPED\r\r>?\r\r>")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            try await session.initialize()
            #expect(await transport.received.prefix(3) == ["ATZ", "ATWS", "ATE0"])
        }
    }

    /// The WiCAN refuses `ATCAF0`: it adds the length byte by itself.
    @Test func sendsBareRequestsWhenTheAdapterFormats() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATCAF0"]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            #expect(await harness.session.info.addsLengthByte)
            #expect(try await harness.request("evc", "222002") == .positive([0x0E, 0x10]))
            #expect(harness.sent.last == "222002")
            guard case .positive(let cells) = try await harness.request("lbc", "2141") else {
                Issue.record("no cells")
                return
            }
            #expect(cells.count == 124)
        }
    }

    /// With a wrong guess about the framing, or about who gets it, the van would receive other bytes
    /// than those that were checked.
    @Test(arguments: ["ATCAF0", "ATSH7E4", "ATCRA7EC"], ["", "STOPPED", "CAN ERROR", "7EC056220020D7DAAAA"])
    func believesOnlyAClearYes(_ setting: String, _ answer: String) async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, count in
                command == setting && count == 0 ? .line(answer)
                    : command == "03222002" ? .line("7EC056220020D7DAAAA") : ScriptedTransport.ordinary(command)
            }
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            // The adapter is known to take the framing or not only once it is set up.
            let expected = setting == "ATCAF0" ? SessionError.adapterUnsupported(command: setting) : .adapterRestarted
            await #expect(throws: expected) { try await session.request(evc, bytes("222002")) }
            #expect(session.log.vehicleRequests.isEmpty)
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(session.log.sent.count { $0 == "ATZ" } == 2)
        }
    }

    @Test func reportsAnAdapterThatRefusesEveryReset() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, _ in
                AdapterLink.resets.contains(command) ? .line("?") : ScriptedTransport.ordinary(command)
            }
            try await session.open()
            await #expect(throws: SessionError.adapterUnsupported(command: "ATZ")) { try await session.initialize() }
        }
    }

    /// The length byte 04 is also the service that clears the faults of every computer, which an
    /// adapter back to its first settings would send.
    @Test func setsTheFramingAgainBeforeALengthThatIsAlsoAService() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            _ = try await harness.request("evc", "222002")
            let start = harness.sent.count
            _ = try await harness.request("evc", "22200220")
            #expect(harness.sent.dropFirst(start) == ["ATCAF0", "ATSH7E4", "ATCRA7EC", "ATFCSH7E4", "0422200220"])
        }
    }

    // MARK: Selecting a computer

    @Test func selectsOnlyWhenTheComputerChanges() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let start = harness.sent.count
            _ = try await harness.request("evc", "222002")
            _ = try await harness.request("evc", "223203")
            _ = try await harness.request("lbc", "2101")
            _ = try await harness.request("evc", "222003")
            #expect(harness.sent.dropFirst(start) == [
                "ATSH7E4", "ATCRA7EC", "ATFCSH7E4", "ATFCSD300000", "ATFCSM1", "03222002", "03223203",
                "ATSH79B", "ATCRA7BB", "ATFCSH79B", "022101",
                "ATSH7E4", "ATCRA7EC", "ATFCSH7E4", "03222003",
            ])
        }
    }

    @Test func stopsFlowControlCommandsOnceRefused() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATFCSH"]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            _ = try await harness.request("evc", "222002")
            #expect(await !harness.session.info.supportsFlowControlSetup)
            let start = harness.sent.count
            // The adapter guesses the wrong id for this computer: its long answers are cut.
            await #expect(throws: SessionError.brokenReply(.incomplete(expected: 51, received: 6))) {
                try await harness.request("lbc", "2101")
            }
            #expect(harness.sent.dropFirst(start) == ["ATSH79B", "ATCRA7BB", "022101", "022101"])
        }
    }

    // MARK: Requests

    @Test func refusesAnythingButReads() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let start = harness.sent.count
            for request in ["14FFFFFF", "1003", "3E00", "2701", "2E200200", "3101FF00", "1101", "04"] {
                await #expect(throws: RequestPolicyError.notReadOnly(service: bytes(request)[0])) {
                    try await harness.request("evc", request)
                }
            }
            await #expect(throws: RequestPolicyError.empty) { try await harness.request("evc", "") }
            await #expect(throws: RequestPolicyError.tooLong) { try await harness.request("evc", "2220022003200420") }
            #expect(harness.sent.count == start)
        }
    }

    @Test func readsLongAnswers() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            guard case .positive(let data) = try await harness.request("lbc", "2141") else {
                Issue.record("no answer")
                return
            }
            #expect(data.count == 124)
        }
    }

    @Test func retriesACutAnswerOnce() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.dropConsecutiveFrame = 1
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            guard case .positive = try await harness.request("lbc", "2141") else {
                Issue.record("no answer")
                return
            }
            #expect(harness.session.log.vehicleRequests == ["022141", "022141"])
        }
    }

    @Test(arguments: ["7EC0562", "7EC2056200200000000", "DATA ERROR", "BUFFER FULL", "CAN ERROR"])
    func retriesADamagedAnswerOnce(_ damaged: String) async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, count in
                command == "03222002" ? .line(count == 0 ? damaged : "7EC056220020D7DAAAA") : ScriptedTransport.ordinary(command)
            }
            try await session.open()
            let reply = try await session.request(VehicleDefinition.kangoo[ecu: "evc"], bytes("222002"))
            #expect(reply == .positive([0x0D, 0x7D]))
            #expect(session.log.vehicleRequests == ["03222002", "03222002"])
        }
    }

    @Test func asksNothingOfASleepingVan() async throws {
        try await Harness.run(.ze33, .asleep) { harness in
            try await harness.connect()
            await harness.session.setVanAsleep(true)
            await #expect(throws: SessionError.vehicleAsleep) { try await harness.request("evc", "222002") }
            #expect(try await harness.session.readVoltage() == 12.6)
            #expect(harness.session.log.vehicleRequests.isEmpty)
            await harness.session.setVanAsleep(false)
            await #expect(throws: SessionError.adapter(.noData)) { try await harness.request("evc", "222002") }
        }
    }

    @Test func givesUpAfterOneRetry() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            await #expect(throws: SessionError.adapter(.noData)) { try await harness.request("tpms", "2180") }
            #expect(harness.session.log.vehicleRequests == ["022180", "022180"])
        }
    }

    @Test func doesNotRetryARefusal() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            #expect(try await harness.request("evc", "22FFFF") == .negative(.requestOutOfRange))
            #expect(try await harness.request("evc", "21FF") == .negative(.subFunctionNotSupported))
            #expect(harness.session.log.vehicleRequests == ["0322FFFF", "0221FF"])
        }
    }

    @Test func asksAgainWithALongWaitWhenPending() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, count in
                command == "03222002"
                    ? .line(count == 0 ? "7EC037F2278AAAAAAAA" : "7EC037F2278AAAAAAAA\r7EC056220020D7DAAAA")
                    : ScriptedTransport.ordinary(command)
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            try await session.initialize()
            let reply = try await session.request(VehicleDefinition.kangoo[ecu: "evc"], bytes("222002"))
            #expect(reply == .positive([0x0D, 0x7D]))
            #expect(await transport.received.suffix(4) == ["03222002", "ATSTFF", "03222002", "ATST32"])
            #expect(time.elapsed == 0.5)
        }
    }

    // MARK: Quick replies

    @Test func expectsOneFrameOnceSeen() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            for _ in 0..<3 {
                #expect(try await harness.request("evc", "222002") == .positive([0x0E, 0x10]))
            }
            for _ in 0..<2 { _ = try await harness.request("lbc", "2141") }
            #expect(harness.session.log.vehicleRequests == ["03222002", "032220021", "032220021", "022141", "022141"])
        }
    }

    @Test(arguments: ["?", "NO DATA", "7EC037F2278AAAAAAAA"])
    func dropsTheDigitThatDoesNotWork(_ answer: String) async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                switch command {
                case "032220021": .line(answer)
                case "03222002": .line("7EC056220020D7DAAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            try await session.initialize()
            for _ in 0..<3 {
                let reply = try await session.request(VehicleDefinition.kangoo[ecu: "evc"], bytes("222002"))
                #expect(reply == .positive([0x0D, 0x7D]))
            }
            #expect(session.log.vehicleRequests == ["03222002", "032220021", "03222002", "03222002"])
        }
    }

    /// An error on the network says nothing about the digit.
    @Test func keepsTheDigitAfterANetworkError() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, count in
                switch command {
                case "032220021" where count == 0: .line("CAN ERROR")
                case "03222002", "032220021": .line("7EC056220020D7DAAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            try await session.open()
            for _ in 0..<3 { _ = try await session.request(VehicleDefinition.kangoo[ecu: "evc"], bytes("222002")) }
            #expect(session.log.vehicleRequests == ["03222002", "032220021", "03222002", "032220021"])
        }
    }

    /// The van did not get the request with the digit: the plain one still has its second try.
    @Test func retriesAfterARefusedDigit() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, count in
                switch command {
                case "032220021": .line("?")
                case "03222002": .line(count == 1 ? "NO DATA" : "7EC056220020D7DAAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            try await session.open()
            for _ in 0..<2 {
                let reply = try await session.request(VehicleDefinition.kangoo[ecu: "evc"], bytes("222002"))
                #expect(reply == .positive([0x0D, 0x7D]))
            }
            #expect(session.log.vehicleRequests == ["03222002", "032220021", "03222002", "03222002"])
        }
    }

    /// `?` means that the adapter does not know the digit: no other request tries it.
    @Test func forgetsTheDigitForAllRequestsWhenNotUnderstood() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["032220021"]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            for _ in 0..<2 { _ = try await harness.request("evc", "222002") }
            for _ in 0..<2 { _ = try await harness.request("evc", "223203") }
            #expect(harness.session.log.vehicleRequests == ["03222002", "032220021", "03222002", "03223203", "03223203"])
        }
    }

    // MARK: Timeouts, restarts and lost links

    @Test func neverGivesALateAnswerToTheNextCommand() async throws {
        try await VirtualTime.run { time in
            // The first answer comes after the timeout, before the interruption had any effect.
            let transport = ScriptedTransport(clock: time.clock, interruption: .silence) { command, _ in
                switch command {
                case "03222002": .text("7EC056220020D7DAAAA\r\r>", after: 3.5)
                case "03223203": .line("7EC0562320302F8AAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            try await session.initialize()
            await #expect(throws: SessionError.timeout) { try await session.request(evc, bytes("222002")) }
            #expect(time.elapsed == 3.5)
            #expect(try await session.request(evc, bytes("223203")) == .positive([0x02, 0xF8]))
            // The prompt came back in time: no need to set the adapter up again.
            #expect(await transport.received.count { $0 == "ATZ" } == 1)
        }
    }

    @Test func setsUpAgainWhenThePromptIsLost() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock, interruption: .silence) { command, count in
                switch command {
                // Comes long after the timeout, in the middle of the next set-up.
                case "03222002": .text("7EC056220020D7DAAAA\r\r>", after: 4.1)
                case "03223203": .line("7EC0562320302F8AAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            try await session.initialize()
            await #expect(throws: SessionError.timeout) { try await session.request(evc, bytes("222002")) }
            #expect(try await session.request(evc, bytes("223203")) == .positive([0x02, 0xF8]))
            #expect(await transport.received.count { $0 == "ATZ" } == 2)
            #expect(await transport.received.count { $0 == "ATSH7E4" } == 2)
        }
    }

    @Test func setsUpAgainWhenTheAdapterRestarts() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, count in
                command == "03222002"
                    ? .line(count == 0 ? "\r\rELM327 v1.5" : "7EC056220020D7DAAAA")
                    : ScriptedTransport.ordinary(command)
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            try await session.initialize()
            await #expect(throws: SessionError.adapterRestarted) { try await session.request(evc, bytes("222002")) }
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(await transport.received.count { $0 == "ATZ" } == 2)
            #expect(await transport.received.count { $0 == "ATSH7E4" } == 2)
        }
    }

    /// The adapter restarts between two requests: nothing asked for the banner that comes.
    @Test func noticesARestartWhileIdle() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                command.hasPrefix("03222002")
                    ? .text("7EC056220020D7DAAAA\r\r>\r\rELM327 v1.5\r\r>")
                    : ScriptedTransport.ordinary(command)
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            try await session.initialize()
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(await transport.received.count { $0 == "ATZ" } == 2)
        }
    }

    /// The adapter restarts between two lines of the same request: the rest must not be sent.
    @Test(arguments: ["\r\rELM327 v1.5\r\r>", "LV RESET\r\r>", "7EC05622002DEAD"])
    func stopsInTheMiddleOfARequest(_ unasked: String) async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, count in
                switch command {
                case "ATSH7E4" where count == 0: .text("OK\r\r>" + unasked)
                case "03222002": .line("7EC056220020D7DAAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            await #expect(throws: SessionError.adapterRestarted) { try await session.request(evc, bytes("222002")) }
            #expect(session.log.sent.last == "ATSH7E4")
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(session.log.sent.count { $0 == "ATZ" } == 2)
        }
    }

    /// Text without its prompt belongs to an answer that is still coming.
    @Test func setsUpAgainAfterATextWithoutPrompt() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, _ in
                switch command {
                case "03222002": .text("7EC056220020D7DAAAA\r\r>7EC05622002")
                case "03223203": .line("7EC0562320302F8AAAA")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            _ = try await session.request(evc, bytes("222002"))
            #expect(try await session.request(evc, bytes("223203")) == .positive([0x02, 0xF8]))
            #expect(session.log.sent.count { $0 == "ATZ" } == 2)
        }
    }

    /// The space that should stop the adapter only wakes it.
    @Test func noticesARestartWhileInterrupting() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time, interruption: .line("ELM327 v1.5")) { command, count in
                command == "03222002"
                    ? (count == 0 ? .silence : .line("7EC056220020D7DAAAA"))
                    : ScriptedTransport.ordinary(command)
            }
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            await #expect(throws: SessionError.timeout) { try await session.request(evc, bytes("222002")) }
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(session.log.sent.count { $0 == "ATZ" } == 2)
        }
    }

    @Test func doesNotTakeALateAnswerForTheGreeting() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time, interruption: .silence) { command, count in
                switch command {
                case "03222002": count == 0 ? .silence : .line("7EC056220020D7DAAAA")
                case "ATZ" where count == 1: .text("7EC05622002DEADAAAA\r\r>ELM327 v1.5\r\r>")
                default: ScriptedTransport.ordinary(command)
                }
            }
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            await #expect(throws: SessionError.timeout) { try await session.request(evc, bytes("222002")) }
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(session.log.sent.count { $0 == "ATZ" } == 2)
            #expect(await session.info.elmVersion == "ELM327 v1.5")
        }
    }

    @Test func setsUpAgainAfterAnInternalError() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, count in
                command == "03222002" ? .line(count == 0 ? "ERR94" : "7EC056220020D7DAAAA") : ScriptedTransport.ordinary(command)
            }
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            await #expect(throws: SessionError.adapter(.internalError)) { try await session.request(evc, bytes("222002")) }
            #expect(try await session.request(evc, bytes("222002")) == .positive([0x0D, 0x7D]))
            #expect(session.log.sent.count { $0 == "ATZ" } == 2)
        }
    }

    @Test(arguments: ["ATIGN", "ATDP", "STSN", "STVR"])
    func takesAGreetingForARestart(_ command: String) {
        #expect(ElmReplyParser.parse("ELM327 v1.5\r\r", command: command) == .failure(.adapterRestarted))
        #expect(ElmReplyParser.parse("ELM327 v1.5\r\r", command: "STI") == .text(["ELM327 v1.5"]))
    }

    @Test func givesUpOnALinkThatTakesNothingMore() async throws {
        try await VirtualTime.run { time in
            let transport = StuckTransport(ScriptedTransport(clock: time.clock) { command, _ in ScriptedTransport.ordinary(command) })
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            try await session.initialize()
            await transport.getStuck()
            let start = time.elapsed
            await #expect(throws: SessionError.disconnected) { try await session.readVoltage() }
            #expect(time.elapsed == start + 5)
        }
    }

    @Test func closingEndsAWriteUnderWay() async throws {
        try await VirtualTime.run { time in
            let transport = StuckTransport(ScriptedTransport(clock: time.clock) { command, _ in ScriptedTransport.ordinary(command) })
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            await transport.getStuck()
            let caller = Task(executorPreference: time) { try await session.readVoltage() }
            try await time.sleep(1)
            await session.close()
            await #expect(throws: SessionError.disconnected) { try await caller.value }
            #expect(time.elapsed == 1)
        }
    }

    /// The turn can be held for as long as the owner reads a question.
    @Test func aCancelledCallerLeavesTheQueueAtOnce() async throws {
        try await VirtualTime.run { time in
            let lock = AsyncLock()
            let holder = Task(executorPreference: time) { try await lock.withLock { try await time.sleep(100) } }
            try await time.sleep(1)
            let waiter = Task(executorPreference: time) { try await lock.withLock {} }
            let next = Task(executorPreference: time) { try await lock.withLock { time.elapsed } }
            try await time.sleep(1)
            waiter.cancel()
            await #expect(throws: CancellationError.self) { try await waiter.value }
            #expect(time.elapsed == 2)
            try await holder.value
            #expect(try await next.value == 100)
        }
    }

    @Test func endsWaitingWhenTheLinkBreaks() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                command == "03222002" ? .hangUp : ScriptedTransport.ordinary(command)
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            let evc = VehicleDefinition.kangoo[ecu: "evc"]
            try await session.open()
            try await session.initialize()
            let start = time.elapsed
            let callers = ["222002", "223203"].map { request in
                Task(executorPreference: time) { try await session.request(evc, bytes(request)) }
            }
            for caller in callers {
                await #expect(throws: SessionError.disconnected) { try await caller.value }
            }
            #expect(time.elapsed == start)
        }
    }

    @Test func readsTheAnswerOfACancelledCaller() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.latency = 0.2
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            _ = try await harness.request("evc", "222002")
            let cancelled = Task(executorPreference: harness.time) { try await harness.request("evc", "223203") }
            try await harness.time.sleep(0.1)
            cancelled.cancel()
            _ = await cancelled.result
            // The next answer is the right one, not the one the cancelled caller left.
            #expect(try await harness.request("evc", "222002") == .positive([0x0E, 0x10]))
            #expect(!harness.sent.contains("(space)"))
        }
    }

    @Test func answersConcurrentCallersInTurn() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.latency = 0.05
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            async let soc = harness.request("evc", "222002")
            async let sohReply = harness.request("evc", "223206")
            async let outside = harness.request("evc", "2233B1")
            #expect(try await soc == .positive([0x0E, 0x10]))
            #expect(try await sohReply == .positive([91]))
            #expect(try await outside == .positive([54]))
        }
    }

    // MARK: Listening

    @Test func listensToOneFrame() async throws {
        try await Harness.run(.ze33, .charging) { harness in
            try await harness.connect()
            let frames = try await harness.session.listen(to: 0x654, for: 0.7)
            #expect(frames.map(\.id) == [0x654])
            #expect(Array(harness.sent.suffix(3)) == ["ATCRA654", "ATMA", "(space)"])
            #expect(harness.session.log.vehicleRequests.isEmpty)
        }
    }

    @Test func selectsAgainAfterListening() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            _ = try await harness.request("evc", "222002")
            #expect(try await !harness.session.listen(for: 1.5).isEmpty)
            let start = harness.sent.count
            _ = try await harness.request("evc", "222002")
            #expect(harness.sent.dropFirst(start) == ["ATSH7E4", "ATCRA7EC", "ATFCSH7E4", "032220021"])
        }
    }

    @Test func hearsNothingFromASleepingVan() async throws {
        try await Harness.run(.ze33, .asleep) { harness in
            try await harness.connect()
            #expect(try await harness.session.listen(for: 1.5).isEmpty)
            #expect(harness.time.elapsed == 1.5)
            #expect(await harness.session.info.supportsMonitoring)
        }
    }

    /// Without its filter, the adapter would hear nothing of a van that is awake.
    @Test func givesUpListeningWithoutAFilter() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATAR", "ATCRA"]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            #expect(try await harness.session.listen(for: 1).isEmpty)
            #expect(await !harness.session.info.supportsMonitoring)
            #expect(!harness.sent.contains("ATMA"))
        }
    }

    /// The van was heard, even if the adapter does not stop talking properly.
    @Test func keepsTheFramesHeardWithoutAPrompt() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time, interruption: .silence) { command, _ in
                command == "ATMA" ? .text("6540000008C2D000000\r") : ScriptedTransport.ordinary(command)
            }
            try await session.open()
            #expect(try await session.listen(for: 1).map(\.id) == [0x654])
        }
    }

    @Test func givesUpListeningWhenRefused() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATMA"]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            #expect(try await harness.session.listen(for: 1.5).isEmpty)
            #expect(await !harness.session.info.supportsMonitoring)
            let start = harness.sent.count
            #expect(try await harness.session.listen(to: 0x654, for: 0.7).isEmpty)
            #expect(harness.sent.count == start)
            #expect(try await harness.request("evc", "222002") == .positive([0x0E, 0x10]))
        }
    }

    @Test func givesUpListeningWhenTheAdapterOnlySaysOk() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                command == "ATMA" ? .line("OK") : ScriptedTransport.ordinary(command)
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            try await session.initialize()
            #expect(try await session.listen(for: 1.5).isEmpty)
            #expect(await !session.info.supportsMonitoring)
        }
    }

    @Test func fallsBackWhenAutomaticReceptionIsRefused() async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.refusedCommands = ["ATAR"]
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            _ = try await harness.request("evc", "222002")
            #expect(try await !harness.session.listen(for: 1.5).isEmpty)
            #expect(harness.sent.suffix(4) == ["ATAR", "ATCRA", "ATMA", "(space)"])
        }
    }

    /// A busy network fills the adapter's memory: what was heard before counts.
    @Test func keepsTheFramesHeardBeforeAnOverflow() async throws {
        try await VirtualTime.run { time in
            let transport = ScriptedTransport(clock: time.clock) { command, _ in
                command == "ATMA"
                    ? .line("6540000008C2D000000\r654000000\rBUFFER FULL")
                    : ScriptedTransport.ordinary(command)
            }
            let session = ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
            try await session.open()
            try await session.initialize()
            let frames = try await session.listen(to: 0x654, for: 0.7)
            #expect(frames.first?.data == bytes("0000008C2D000000"))
            #expect(await session.info.supportsMonitoring)
            #expect(await !transport.received.contains(" "))
        }
    }

    @Test func readsTheVoltage() async throws {
        try await Harness.run(.ze33, .asleep) { harness in
            try await harness.connect()
            #expect(try await harness.session.readVoltage() == 12.6)
        }
    }

    @Test func runsConsoleCommands() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let console = ConsoleGuard(policy: harness.definition.policy)
            guard case .adapterCommand(let known) = console.check("at dp"),
                  case .adapterCommand(let unknown) = console.check("STSN") else {
                Issue.record("refused by the guard")
                return
            }
            #expect(try await harness.session.adapterCommand(known) == ["ISO 15765-4 (CAN 11/500)"])
            await #expect(throws: SessionError.adapter(.unknownCommand)) {
                try await harness.session.adapterCommand(unknown)
            }
        }
    }
}
