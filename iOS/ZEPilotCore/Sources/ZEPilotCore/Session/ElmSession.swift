import Foundation

/// The dialogue with one adapter over one connection. One command at a time, in order of arrival.
///
/// Nothing reaches the van except through `RequestPolicy`: `request` only sends reads, `listen`
/// sends nothing, and clearing fault codes belongs to `FaultClearer`.
public actor ElmSession {
    private static let resetTimeout: TimeInterval = 5
    private static let commandTimeout: TimeInterval = 2
    private static let requestTimeout: TimeInterval = 3
    /// With the longest waiting time, the adapter alone may take more than a second per frame.
    private static let patientTimeout: TimeInterval = 6
    private static let normalWaitingTime = "ATST32"
    private static let longWaitingTime = "ATSTFF"
    private static let bareFraming = "ATCAF0"
    /// The length that is also the service that clears the faults of every computer.
    private static let ambiguousLength = 0x04

    public private(set) var info = AdapterInfo()
    public nonisolated let log: AdapterLog

    private let link: AdapterLink
    private let policy: RequestPolicy
    private let clock: EngineClock
    private let lock = AsyncLock()

    /// Set by the monitor. No request leaves while it holds.
    private var isVanAsleep = false
    private var isReady = false
    private var wasReady = false
    /// The computer the adapter is set up to talk to.
    private(set) var selectedEcuId: String?
    private var hasFlowControlData = false
    private var quickReplies = QuickReplies()

    public init(transport: any AdapterTransport, definition: VehicleDefinition, clock: EngineClock = .system) {
        self.init(
            transport: transport, policy: definition.policy, clock: clock,
            log: AdapterLog(identityRequests: definition.identityRequests)
        )
    }

    init(transport: any AdapterTransport, policy: RequestPolicy, clock: EngineClock, log: AdapterLog) {
        self.policy = policy
        self.clock = clock
        self.log = log
        link = AdapterLink(transport: transport, clock: clock, log: log)
    }

    /// Opens the transport. Throws its own error when it cannot.
    public func open() async throws {
        try await link.open()
    }

    public func close() async {
        await link.close()
    }

    // MARK: Setting the adapter up

    /// Resets the adapter, sets it up and finds out what it is.
    @discardableResult
    public func initialize() async throws -> AdapterInfo {
        try await exclusively {
            try await setUp()
            return info
        }
    }

    /// Voltage of the van's 12 V network, or nil when the adapter does not measure it.
    public func readVoltage() async throws -> Double? {
        try await exclusively {
            try await prepare()
            return try await answer(to: "ATRV")?.first.flatMap(Self.volts)
        }
    }

    /// Sends one of the commands `ConsoleGuard` allows. Throws when the adapter refuses it.
    public func adapterCommand(_ command: ConsoleGuard.AdapterCommand) async throws -> [String] {
        try await exclusively {
            try await prepare()
            guard let lines = try await answer(to: command.text) else { throw SessionError.adapter(.unknownCommand) }
            return lines
        }
    }

    private func exclusively<Value>(_ work: () async throws -> Value) async throws -> Value {
        try await lock.withLock {
            try Task.checkCancellation()
            return try await work()
        }
    }

    /// Sets the adapter up again when it lost its settings or when answers may be out of step.
    private func prepare() async throws {
        if try await link.needsReset() { isReady = false }
        if !isReady { try await setUp() }
    }

    private func setUp() async throws {
        do {
            do {
                try await applySettings()
            } catch SessionError.adapterRestarted {
                // The end of an earlier restart arrived late: start over once it is quiet.
                try await applySettings()
            }
        } catch SessionError.timeout, SessionError.adapterRestarted, SessionError.adapter(.internalError) {
            throw SessionError.adapterSilent
        }
    }

    private func applySettings() async throws {
        isReady = false
        selectedEcuId = nil
        hasFlowControlData = false
        // What this adapter cannot do does not change when it restarts.
        var info = AdapterInfo()
        info.supportsMonitoring = self.info.supportsMonitoring
        info.supportsFlowControlSetup = self.info.supportsFlowControlSetup
        self.info = info

        let isInStep = await link.isInStep
        if wasReady || !isInStep { try await link.settle() }
        wasReady = true
        try await reset()
        try await require("ATE0")
        try await require("ATL0")
        try await prefer("ATS0")
        try await require("ATH1")
        try await prefer("ATAL")
        self.info.addsLengthByte = try await adapterFormats()
        try await prefer("ATAT1")
        try await prefer(Self.normalWaitingTime)
        try await require("ATSP6")

        guard let version = try await answer(to: "ATI")?.first else {
            throw SessionError.adapterUnsupported(command: "ATI")
        }
        self.info.elmVersion = version
        let device = try await question("AT@1")
        self.info.stn = try await question("STI")
        self.info.deviceDescription = try await question("STDI") ?? device
        self.info.voltage = try await question("ATRV").flatMap(Self.volts)
        isReady = true
    }

    /// Whether the adapter puts the length in front of a request by itself, because it cannot be
    /// told not to. Any other answer than a clear one is an error: with a wrong guess the van would
    /// get other bytes than those that were checked.
    private func adapterFormats() async throws -> Bool {
        switch try await outcome(of: Self.bareFraming) {
        case .accepted: return false
        case .refused:
            info.refusedCommands.append(Self.bareFraming)
            return true
        case .unclear: throw SessionError.adapterUnsupported(command: Self.bareFraming)
        }
    }

    private enum ResetOutcome {
        case done, refused, silent
    }

    private func reset() async throws {
        var isRefused = false
        for command in AdapterLink.resets {
            switch try await reset(with: command) {
            case .done: return
            case .refused: isRefused = true
            case .silent: continue
            }
        }
        throw isRefused ? SessionError.adapterUnsupported(command: "ATZ") : .adapterSilent
    }

    /// The first text may be the end of an old line, such as an interrupted listening or a late
    /// answer of the van: read on until the adapter introduces itself.
    private func reset(with command: String) async throws -> ResetOutcome {
        let deadline = clock.now().addingTimeInterval(Self.resetTimeout)
        var text: String?
        do {
            text = try await link.exchange(command, timeout: Self.resetTimeout)
        } catch .timeout {
            return .silent
        }
        while let received = text {
            switch ElmReplyParser.parse(received, command: command) {
            case .failure(.unknownCommand): return .refused
            case .text(let lines) where !lines.isEmpty && ElmReplyParser.frames(in: received + "\r").isEmpty: return .done
            default: text = try await link.nextReply(within: max(0, deadline.timeIntervalSince(clock.now())))
            }
        }
        return .silent
    }

    private static func volts(_ text: String) -> Double? {
        text.firstMatch(of: /[0-9]+(\.[0-9]+)?/).flatMap { Double($0.output.0) }
    }

    // MARK: Adapter commands

    private enum SettingOutcome {
        case accepted, refused, unclear
    }

    /// Sends a setting. Only an `OK` says that the adapter took it.
    private func outcome(of setting: String) async throws -> SettingOutcome {
        guard let text = try await text(for: setting) else { return .unclear }
        switch ElmReplyParser.parse(text, command: setting) {
        case .failure(let failure) where failure.needsNewInitialization: throw restart(after: failure)
        case .failure(.unknownCommand): return .refused
        case .text(let lines) where lines.contains { $0.uppercased().hasSuffix("OK") }: return .accepted
        default: return .unclear
        }
    }

    private func accepts(_ setting: String) async throws -> Bool {
        try await outcome(of: setting) == .accepted
    }

    /// Sends a setting the app cannot do without. Once the adapter is set up, an unclear answer means
    /// that it is no longer in the state it was left in: it is set up again, not given up.
    private func require(_ setting: String) async throws {
        switch try await outcome(of: setting) {
        case .accepted: return
        case .unclear where isReady: throw restart(after: .adapterRestarted)
        case .refused, .unclear: throw SessionError.adapterUnsupported(command: setting)
        }
    }

    private func prefer(_ setting: String) async throws {
        if try await !accepts(setting) { info.refusedCommands.append(setting) }
    }

    /// The first line of the answer, or nil when the adapter does not know the command.
    private func question(_ command: String) async throws -> String? {
        let line = try await answer(to: command)?.first
        if line == nil { info.refusedCommands.append(command) }
        return line
    }

    /// The lines of the answer, or nil when the adapter does not know the command.
    private func answer(to command: String) async throws -> [String]? {
        guard let text = try await text(for: command) else { return nil }
        switch ElmReplyParser.parse(text, command: command) {
        case .text(let lines): return lines
        case .failure(let failure) where failure.needsNewInitialization: throw restart(after: failure)
        case .failure, .frames, .payload: return nil
        }
    }

    /// Nil when the adapter stayed silent but gave its prompt back: some copies hang on the commands
    /// they do not know.
    private func text(for command: String) async throws -> String? {
        do {
            return try await link.exchange(command, timeout: Self.commandTimeout)
        } catch .timeout {
            guard await link.isInStep else { throw SessionError.timeout }
            return nil
        }
    }

    /// Forgets the settings, which the adapter lost, and names the error to report.
    private func restart(after failure: ElmFailure) -> SessionError {
        isReady = false
        return failure == .internalError ? .adapter(failure) : .adapterRestarted
    }

    private func select(_ ecu: EcuDefinition) async throws {
        guard selectedEcuId != ecu.id else { return }
        selectedEcuId = nil
        try await require("ATSH" + Hex.canId(ecu.tx))
        try await require("ATCRA" + Hex.canId(ecu.rx))
        if info.supportsFlowControlSetup { try await setUpFlowControl(for: ecu) }
        selectedEcuId = ecu.id
    }

    /// Long answers stop after their first frame until the adapter says "go on" with the right id.
    /// Left to itself, it guesses that id from the answer, which is wrong for most computers here.
    private func setUpFlowControl(for ecu: EcuDefinition) async throws {
        var commands = ["ATFCSH" + Hex.canId(ecu.tx)]
        if !hasFlowControlData { commands += ["ATFCSD300000", "ATFCSM1"] }
        for command in commands {
            guard try await accepts(command) else {
                info.supportsFlowControlSetup = false
                return
            }
        }
        hasFlowControlData = true
    }

    // MARK: Requests

    /// Asks a computer for something. Throws `RequestPolicyError` when the request does more than
    /// read, and `SessionError` when there is no usable answer.
    public func request(_ ecu: EcuDefinition, _ bytes: [UInt8]) async throws -> DiagnosticReply {
        let request = try policy.readRequest(bytes)
        return try await exclusively {
            try checkTheVanIsAwake()
            try await prepare()
            let reply = try await ask(request, on: ecu)
            guard reply == .pending else { return reply }
            try await clock.sleep(0.5)
            return try await withLongWaitingTime {
                try await transmit(request, to: ecu, timeout: Self.patientTimeout).reply
            }
        }
    }

    /// Asks once and never again, whatever happens, to find out whether the van is awake.
    func probe(_ ecu: EcuDefinition, _ bytes: [UInt8]) async throws -> DiagnosticReply {
        let request = try policy.readRequest(bytes)
        return try await exclusively {
            try await prepare()
            return try await askPlainly(request, on: ecu)
        }
    }

    /// Tells the session whether the van's network is silent, in which case nothing may be asked.
    func setVanAsleep(_ isAsleep: Bool) {
        isVanAsleep = isAsleep
    }

    private func checkTheVanIsAwake() throws(SessionError) {
        if isVanAsleep { throw .vehicleAsleep }
    }

    /// Clears the fault codes of one computer. Sent once and never repeated, whatever happens.
    ///
    /// Throws without sending it when the adapter must be set up first: that takes seconds, and the
    /// speed checked before would no longer be known.
    func clearFaults(_ request: VehicleRequest, on ecu: EcuDefinition) async throws -> DiagnosticReply {
        try await exclusively {
            try checkTheVanIsAwake()
            guard isReady, try await !link.needsReset() else { throw SessionError.adapterRestarted }
            // Erasing takes longer than reading: give the computer time to say that it is done.
            return try await withLongWaitingTime {
                try await transmit(request, to: ecu, timeout: Self.patientTimeout).reply
            }
        }
    }

    /// Asks, and asks once more when the first try failed in a way the second may not.
    private func ask(_ request: VehicleRequest, on ecu: EcuDefinition) async throws -> DiagnosticReply {
        var isLastTry = false
        if quickReplies.applies(to: request, on: ecu) {
            do {
                let reply = try await transmit(request, to: ecu, expectsOneFrame: true).reply
                if reply != .pending { return reply }
                quickReplies.drop(request, on: ecu)
                isLastTry = true
            } catch SessionError.adapter(.unknownCommand) {
                // The van did not get it.
                quickReplies.refuse()
            } catch let error as SessionError where error.isWorthRetrying {
                if error.isEmptyOrCut { quickReplies.drop(request, on: ecu) }
                isLastTry = true
            }
        }
        do {
            return try await askPlainly(request, on: ecu)
        } catch let error as SessionError where error.isWorthRetrying && !isLastTry {
            try Task.checkCancellation()
            return try await askPlainly(request, on: ecu)
        }
    }

    private func askPlainly(_ request: VehicleRequest, on ecu: EcuDefinition) async throws -> DiagnosticReply {
        let answer = try await transmit(request, to: ecu)
        if answer.frameCount == 1, answer.reply != .pending { quickReplies.learn(request, on: ecu) }
        return answer.reply
    }

    private func transmit(
        _ request: VehicleRequest,
        to ecu: EcuDefinition,
        expectsOneFrame: Bool = false,
        timeout: TimeInterval = ElmSession.requestTimeout
    ) async throws -> (reply: DiagnosticReply, frameCount: Int) {
        if !info.addsLengthByte, request.bytes.count == Self.ambiguousLength {
            // If the adapter had restarted without a word, it would take this length for a service.
            selectedEcuId = nil
            try await require(Self.bareFraming)
        }
        try await select(ecu)
        let length = info.addsLengthByte ? "" : Hex.string([UInt8(request.bytes.count)])
        let line = length + Hex.string(request.bytes) + (expectsOneFrame ? "1" : "")
        // Setting the adapter up takes time. A caller cancelled meanwhile may be an app about to be
        // suspended: what it checked before would no longer be true once it runs again.
        try Task.checkCancellation()
        let text = try await link.exchange(line, timeout: timeout)
        var messages: [[UInt8]] = []
        var frameCount = 0
        switch ElmReplyParser.parse(text, command: line) {
        case .failure(let failure) where failure.needsNewInitialization: throw restart(after: failure)
        case .failure(let failure): throw SessionError.adapter(failure)
        case .payload(let bytes): messages = [bytes]
        case .frames(let frames):
            frameCount = frames.count { $0.id == ecu.rx }
            do {
                messages = try IsoTpAssembler.assemble(frames, from: ecu.rx)
            } catch {
                throw SessionError.brokenReply(error)
            }
        case .text(let lines) where !lines.isEmpty: throw SessionError.brokenReply(.malformed)
        case .text: break
        }
        guard !messages.isEmpty else { throw SessionError.adapter(.noData) }
        return (DiagnosticReply.interpret(messages, request: request.bytes), frameCount)
    }

    private func withLongWaitingTime<Value>(_ work: () async throws -> Value) async throws -> Value {
        guard !info.refusedCommands.contains(Self.normalWaitingTime),
              try await outcome(of: Self.longWaitingTime) != .refused else { return try await work() }
        let result: Value
        do {
            result = try await work()
        } catch {
            _ = try? await accepts(Self.normalWaitingTime)
            throw error
        }
        // The answer is what matters: failing here only makes the next requests slower.
        _ = try? await accepts(Self.normalWaitingTime)
        return result
    }

    // MARK: Listening

    /// Listens to the frames the van sends by itself, without sending anything on its network.
    /// Returns as soon as one arrives: the given frame, or any when `frame` is nil. Empty when
    /// nothing came or when the adapter cannot listen (`AdapterInfo.supportsMonitoring`).
    public func listen(to frame: UInt32? = nil, for duration: TimeInterval) async throws -> [CanFrame] {
        try await exclusively {
            try await prepare()
            guard info.supportsMonitoring else { return [] }
            selectedEcuId = nil
            guard try await setFilter(frame) else {
                info.supportsMonitoring = false
                return []
            }
            let isWanted: @Sendable (CanFrame) -> Bool = { frame == nil || $0.id == frame }
            let command = "ATMA"
            let (text, endedByItself) = try await link.collect(command, for: duration) {
                ElmReplyParser.frames(in: $0).contains(where: isWanted)
            }
            if ElmReplyParser.announcesRestart(text) { throw restart(after: .adapterRestarted) }
            if endedByItself {
                switch ElmReplyParser.parse(text, command: command) {
                case .failure(.unknownCommand), .text(["OK"]): info.supportsMonitoring = false
                default: break
                }
            }
            return ElmReplyParser.frames(in: text).filter(isWanted)
        }
    }

    /// Without the right filter, silence would not mean that the van sleeps.
    private func setFilter(_ frame: UInt32?) async throws -> Bool {
        if let frame { return try await accepts("ATCRA" + Hex.canId(frame)) }
        if try await accepts("ATAR") { return true }
        return try await accepts("ATCRA")
    }
}
