import Foundation
import Testing
@testable import ZEPilotCore

@Suite(.timeLimit(.minutes(1))) struct FaultClearerTests {
    private static let clearLine = "0414FFFFFF"

    private func clearer(_ harness: Harness, _ session: ElmSession? = nil) -> FaultClearer {
        FaultClearer(session: session ?? harness.session, definition: harness.definition, clock: harness.time.clock)
    }

    private func clearings(_ session: ElmSession) -> [String] {
        session.log.sent.filter { $0.contains("14FFFFFF") }
    }

    @Test func clearsAfterTheChecks() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let evc = harness.definition[ecu: "evc"]
            // Asked before, so that a quick reply would be possible: the clearing must not use one.
            _ = try await harness.request("evc", "222003")
            let preparation = try await clearer(harness).prepare(evc)
            #expect(preparation.checks == ["vehicle.speed", "charge.mode", "vehicle.gear"].map {
                ClearCheck(signalId: $0, outcome: .passed)
            })
            #expect(clearings(harness.session).isEmpty)

            let authorization = try #require(preparation.authorization)
            #expect(authorization.ecuId == "evc")
            let start = harness.sent.count
            let result = try await clearer(harness).clear(authorization)
            #expect(result == ClearResult(accepted: true, refusal: nil, remaining: .none))
            // The framing and the computer are set again right before the only write.
            #expect(harness.sent.dropFirst(start) == [
                "032220031", "ATSTFF", "ATCAF0", "ATSH7E4", "ATCRA7EC", "ATFCSH7E4", Self.clearLine, "ATST32", "031902AF",
            ])
        }
    }

    @Test(arguments: [
        (DemoScenario.driving, ["vehicle.speed", "vehicle.gear"]),
        (.charging, ["charge.mode"]),
    ])
    func refusesWhenAConditionFails(_ scenario: DemoScenario, _ failed: [String]) async throws {
        try await Harness.run(.ze33, scenario) { harness in
            try await harness.connect()
            let preparation = try await clearer(harness).prepare(harness.definition[ecu: "evc"])
            #expect(preparation.authorization == nil)
            let found = preparation.checks.filter { if case .failed = $0.outcome { true } else { false } }
            #expect(found.map(\.signalId) == failed)
        }
    }

    /// No answer is not good enough.
    @Test func refusesWhenTheVanDoesNotSay() async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting(["03222238": "NO DATA"])
            let preparation = try await clearer(harness, session).prepare(harness.definition[ecu: "evc"])
            #expect(preparation.checks.last == ClearCheck(signalId: "vehicle.gear", outcome: .unknown))
            #expect(preparation.authorization == nil)
        }
    }

    @Test func isNotOfferedWithoutAKnownRequest() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            for id in ["abs", "eps", "airbag"] {
                await #expect(throws: ClearError.notOffered(ecuId: id)) {
                    try await clearer(harness).prepare(harness.definition[ecu: id])
                }
            }
        }
    }

    /// Without a clear answer about its version, how to clear a computer is not known.
    @Test(arguments: ["NO DATA", "79A037F2221AAAAAAAA", "79A0562"])
    func isNotOfferedWhenTheVersionIsNotClear(_ answer: String) async throws {
        try await Harness.run { harness in
            let bcb = harness.definition[ecu: "bcb"]
            let answer = answer.replacing("79A", with: Hex.canId(bcb.rx))
            let session = try await harness.intercepting(["03223026": answer])
            await #expect(throws: SessionError.adapter(.noData)) { try await clearer(harness, session).prepare(bcb) }
        }
    }

    @Test func authorizationExpires() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let authorization = try #require(try await clearer(harness).prepare(harness.definition[ecu: "evc"]).authorization)
            try await harness.time.sleep(30.5)
            await #expect(throws: ClearError.expired) { try await clearer(harness).clear(authorization) }
            #expect(clearings(harness.session).isEmpty)
        }
    }

    @Test func authorizationServesOnce() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let authorization = try #require(try await clearer(harness).prepare(harness.definition[ecu: "evc"]).authorization)
            let copy = authorization
            _ = try await clearer(harness).clear(authorization)
            await #expect(throws: ClearError.alreadyUsed) { try await clearer(harness).clear(copy) }
            #expect(clearings(harness.session).count == 1)
        }
    }

    @Test func authorizationBelongsToItsConnection() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let authorization = try #require(try await clearer(harness).prepare(harness.definition[ecu: "evc"]).authorization)
            let other = ElmSession(transport: harness.adapter, definition: harness.definition, clock: harness.time.clock)
            await #expect(throws: ClearError.otherConnection) { try await clearer(harness, other).clear(authorization) }
            #expect(clearings(other).isEmpty)
        }
    }

    /// The van drove off between the confirmation and the checks.
    @Test func checksTheSpeedAgain() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let authorization = try #require(try await clearer(harness).prepare(harness.definition[ecu: "evc"]).authorization)
            await harness.adapter.change(to: .driving)
            await #expect(throws: ClearError.vanMayBeMoving) { try await clearer(harness).clear(authorization) }
            #expect(clearings(harness.session).isEmpty)
        }
    }

    @Test(arguments: [
        ("7EC037F1422AAAAAAAA", NegativeCode.conditionsNotCorrect), ("7EC037F1478AAAAAAAA", nil), ("NO DATA", nil),
        ("CAN ERROR", nil), ("?", nil),
    ])
    func isNeverSentTwice(_ answer: String, _ refusal: NegativeCode?) async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting([Self.clearLine: answer])
            let clearer = clearer(harness, session)
            let authorization = try #require(try await clearer.prepare(harness.definition[ecu: "evc"]).authorization)
            let result = try await clearer.clear(authorization)
            #expect(!result.accepted)
            #expect(result.refusal == refusal)
            guard case .faults(let faults) = result.remaining else {
                Issue.record("the fault should still be there")
                return
            }
            #expect(faults.map(\.codeText) == ["P0560-16"])
            #expect(clearings(session) == [Self.clearLine])
        }
    }

    /// Setting the adapter up again takes seconds: the speed would no longer be known.
    @Test func sendsNothingWhenTheAdapterRestartsAfterTheChecks() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, count in
                switch command {
                case "03222003": .line("7EC0562200300000000")
                // It restarts just after the last check of the speed.
                case "032220031": .text("7EC0562200300000000\r\r>\r\rELM327 v1.5\r\r>")
                case "032233B6": .line("7EC046233B600000000")
                case "03222238": .line("7EC0462223801000000")
                case "031902AF": .line("7EC075902FF05601628")
                case Self.clearLine: .line("7EC0154")
                default: ScriptedTransport.ordinary(command)
                }
            }
            try await session.open()
            let clearer = FaultClearer(session: session, definition: .kangoo, clock: time.clock)
            let authorization = try #require(try await clearer.prepare(VehicleDefinition.kangoo[ecu: "evc"]).authorization)
            let result = try await clearer.clear(authorization)
            #expect(!result.accepted && result.refusal == nil)
            guard case .faults = result.remaining else {
                Issue.record("the fault should still be there")
                return
            }
            #expect(clearings(session).isEmpty)
        }
    }

    /// The app leaves the screen between the last check of the speed and the request.
    @Test func sendsNothingOnceCancelled() async throws {
        try await VirtualTime.run { time in
            let session = ElmSession.scripted(time) { command, _ in
                switch command {
                case "03222003", "032220031": .line("7EC0562200300000000")
                case "032233B6": .line("7EC046233B600000000")
                case "03222238": .line("7EC0462223801000000")
                case "ATSTFF": .text("OK\r\r>", after: 1)
                case Self.clearLine: .line("7EC0154")
                default: ScriptedTransport.ordinary(command)
                }
            }
            try await session.open()
            let clearer = FaultClearer(session: session, definition: .kangoo, clock: time.clock)
            let authorization = try #require(try await clearer.prepare(VehicleDefinition.kangoo[ecu: "evc"]).authorization)
            let clearing = Task(executorPreference: time) { try await clearer.clear(authorization) }
            try await time.sleep(0.5)
            clearing.cancel()
            await #expect(throws: CancellationError.self) { try await clearing.value }
            #expect(clearings(session).isEmpty)
            #expect(session.log.sent.last == "ATST32", "The adapter gets its usual waiting time back")
        }
    }

    @Test func sendsNothingToASleepingVan() async throws {
        try await Harness.run { harness in
            try await harness.connect()
            let authorization = try #require(try await clearer(harness).prepare(harness.definition[ecu: "evc"]).authorization)
            await harness.session.setVanAsleep(true)
            let start = harness.sent.count
            await #expect(throws: SessionError.vehicleAsleep) { try await clearer(harness).clear(authorization) }
            #expect(harness.sent.count == start)
        }
    }

    /// The codes may be gone: the owner must get a result, not an error.
    @Test func reportsALinkLostWhileClearing() async throws {
        try await Harness.run { harness in
            let session = try await harness.intercepting([Self.clearLine: nil])
            let clearer = clearer(harness, session)
            let authorization = try #require(try await clearer.prepare(harness.definition[ecu: "evc"]).authorization)
            let result = try await clearer.clear(authorization)
            #expect(result == ClearResult(accepted: false, refusal: nil, remaining: .noAnswer))
        }
    }
}
