import Foundation

/// Connects to the adapter, keeps the values of the van up to date and reports everything through
/// `events`. One monitor serves one connection: create another one for the next.
///
/// It never wakes the van nor keeps it awake: it listens before asking anything, and stops asking
/// as soon as the van's network is silent.
public actor VehicleMonitor {
    private enum Phase {
        /// Nothing may be asked before the van was heard.
        case searching
        case awake
        case asleep(nextCheck: Date)
    }

    private static let searchTime: TimeInterval = 1.5
    private static let broadcastTime: TimeInterval = 0.7
    private static let sleepCheckPeriod: TimeInterval = 10
    /// Without listening, only a question tells whether the van is awake: ask rarely.
    private static let sleepProbePeriod: TimeInterval = 30
    private static let silentRoundsBeforeSearch = 3
    /// Seconds before each attempt to open a lost link again: about two minutes in all, the time to
    /// come back within reach of the van.
    private static let reconnectDelays: [TimeInterval] = [1, 2, 4, 8, 16, 30, 30, 30]

    /// Everything that happens, in order. One reader only; ends after `stop()`.
    public nonisolated let events: AsyncStream<MonitorEvent>
    public nonisolated let log: AdapterLog

    public private(set) var state = ConnectionState.disconnected
    /// The last reading of each value, current or not: see `Reading.isFresh(at:)`.
    public private(set) var readings: [String: Reading] = [:]

    private let transport: any AdapterTransport
    private let definition: VehicleDefinition
    private let cells: Int
    private let clock: EngineClock
    private let continuation: AsyncStream<MonitorEvent>.Continuation

    /// Held for each question, and for the whole of an exclusive use of the session.
    private let turn = AsyncLock()
    private var session: ElmSession?
    private var running: Task<Void, Never>?
    private var isStopped = false
    private var isPaused = false
    private var idleWaiter: (id: Int, continuation: CheckedContinuation<Void, Never>)?
    private var idleCount = 0
    /// Something changed while the loop was busy: it must look again instead of resting.
    private var hasNews = false

    private var demand: Set<String> = []
    private var refreshRate: RefreshRate

    // What was learned on this connection.
    private var scheduler: PollScheduler
    private var phase = Phase.searching
    private var answeredEcus: Set<String> = []
    private var silentEcus: Set<String> = []
    private var silentRounds = 0
    private var hasConnected = false
    private var reconnectAttempt = 0

    /// - Parameter variant: the van chosen by the owner. It only tells how many cells to expect.
    public init(
        transport: any AdapterTransport,
        definition: VehicleDefinition,
        variant: VehicleVariant,
        refreshRate: RefreshRate = .normal,
        clock: EngineClock = .system
    ) {
        let (events, continuation) = AsyncStream.makeStream(of: MonitorEvent.self)
        self.events = events
        self.continuation = continuation
        log = AdapterLog(identityRequests: definition.identityRequests) { continuation.yield(.log($0)) }
        self.transport = transport
        self.definition = definition
        self.clock = clock
        self.refreshRate = refreshRate
        cells = definition.variant(variant)?.cells ?? 0
        scheduler = PollScheduler(definition: definition, rate: refreshRate, demand: [])
    }

    // MARK: Controls

    /// Connects and starts reading. Does nothing when already started.
    public func start() {
        guard running == nil, !isStopped else { return }
        running = clock.background { [weak self] in await self?.run() }
    }

    /// Closes the connection for good.
    public func stop() async {
        guard !isStopped else { return }
        isStopped = true
        running?.cancel()
        lookAgain()
        await session?.close()
        await running?.value
        setState(.disconnected)
        continuation.finish()
    }

    /// Stops asking, for example while the app is in the background. Returns once nothing is under way.
    public func pause() async {
        isPaused = true
        // A caller cancelled meanwhile has nothing to wait for: nothing more will be sent anyway.
        try? await turn.withLock {}
        // The van may fall asleep before the session is lent or the polling goes on.
        if isPaused { phase = .searching }
    }

    public func resume() {
        guard isPaused else { return }
        isPaused = false
        phase = .searching
        lookAgain()
    }

    /// The values the screens show: ids of signals, elements such as `cell.12`, or calculated values.
    public func setDemand(_ signalIds: Set<String>) {
        guard signalIds != demand else { return }
        demand = signalIds
        scheduler.setDemand(signalIds)
        lookAgain()
    }

    public func setRefreshRate(_ rate: RefreshRate) {
        refreshRate = rate
        scheduler.rate = rate
        lookAgain()
    }

    /// Lends the session for the console, the fault codes and their clearing. The polling waits
    /// until `work` returns. Throws `SessionError.disconnected` when there is no connection.
    ///
    /// While the van sleeps, the adapter can still be asked about itself, but every request to the
    /// van throws `SessionError.vehicleAsleep`: the network is listened to first, to know.
    public func exclusive<Value: Sendable>(
        _ work: @Sendable (ElmSession) async throws -> Value
    ) async throws -> Value {
        try await turn.withLock {
            switch state {
            case .connected, .vehicleAsleep: break
            default: throw SessionError.disconnected
            }
            guard let session else { throw SessionError.disconnected }
            try await makeSureOfTheVan(session)
            return try await work(session)
        }
    }

    /// Listens again unless the van is known to be awake. An adapter that cannot listen is not made
    /// to ask more often than the polling does.
    private func makeSureOfTheVan(_ session: ElmSession) async throws {
        switch phase {
        case .awake: return
        case .asleep: guard await session.info.supportsMonitoring else { return }
        case .searching: break
        }
        _ = try await lookForVan(session)
        // The polling was resting until the next check.
        lookAgain()
    }

    // MARK: Connection

    private func run() async {
        while !isStopped {
            await waitWhilePaused()
            do {
                try await connect()
                try await poll()
            } catch {
                await session?.close()
                session = nil
                guard !isStopped else { return }
                guard let delay = delayBeforeReconnecting(after: error) else { return }
                await idle(delay)
            }
        }
    }

    private func connect() async throws {
        let session = ElmSession(transport: transport, policy: definition.policy, clock: clock, log: log)
        self.session = session
        reportStep(.opening)
        do {
            try await session.open()
        } catch {
            throw ConnectionFailure.transport(message: error.localizedDescription)
        }
        reportStep(.identifyingAdapter)
        try await session.initialize()
        reportStep(.lookingForVan)
        scheduler = PollScheduler(definition: definition, rate: refreshRate, demand: demand)
        phase = .searching
        answeredEcus = []
        restartRounds()
    }

    /// Nil when it is over: the state then says why.
    private func delayBeforeReconnecting(after error: any Error) -> TimeInterval? {
        if case SessionError.adapterUnsupported(let command) = error {
            setState(.failed(.adapterUnsupported(command: command)))
            return nil
        }
        guard hasConnected else {
            switch error {
            case let failure as ConnectionFailure: setState(.failed(failure))
            case SessionError.disconnected: setState(.failed(.lost))
            default: setState(.failed(.adapterSilent))
            }
            return nil
        }
        guard reconnectAttempt < Self.reconnectDelays.count else {
            setState(.failed(.lost))
            return nil
        }
        reconnectAttempt += 1
        setState(.reconnecting(attempt: reconnectAttempt))
        return Self.reconnectDelays[reconnectAttempt - 1]
    }

    /// The steps are only news the first time: later, "reconnecting" says it all.
    private func reportStep(_ step: ConnectionStep) {
        if !hasConnected { setState(.connecting(step)) }
    }

    private func setState(_ newState: ConnectionState) {
        // Once stopped, whoever still holds the session must not bring the connection back on screen.
        guard newState != state, !isStopped || newState == .disconnected else { return }
        state = newState
        continuation.yield(.state(newState))
    }

    // MARK: Polling

    private func poll() async throws {
        while true {
            await waitWhilePaused()
            try Task.checkCancellation()
            let rest = try await turn.withLock {
                // Paused while waiting for its turn: nothing may be sent any more.
                isPaused || isStopped ? 0 : try await takeStep()
            }
            if rest > 0 { await idle(rest) }
        }
    }

    /// Does one thing and returns how long to wait before the next.
    private func takeStep() async throws -> TimeInterval {
        guard let session else { throw SessionError.disconnected }
        switch phase {
        case .awake: return try await askNext(session)
        case .searching: return try await lookForVan(session)
        case .asleep(let nextCheck):
            let rest = nextCheck.timeIntervalSince(clock.now())
            return rest > 0 ? rest : try await lookForVan(session)
        }
    }

    private func askNext(_ session: ElmSession) async throws -> TimeInterval {
        let info = await session.info
        setState(.connected(info))
        let selectedEcuId = await session.selectedEcuId
        switch scheduler.next(at: clock.now(), selectedEcuId: selectedEcuId, canListen: info.supportsMonitoring) {
        case .wait(let rest): return rest
        case .ask(let poll): try await ask(poll, in: session)
        case .detectLayout(let ecuId): try await detectLayout(of: ecuId, in: session)
        case .listen(let frame): try await listen(to: frame, in: session)
        }
        if silentRounds >= Self.silentRoundsBeforeSearch { phase = .searching }
        return 0
    }

    /// Finds out whether the van is awake, by listening if the adapter can.
    private func lookForVan(_ session: ElmSession) async throws -> TimeInterval {
        if await session.info.supportsMonitoring {
            let isHeard = try await hearsTheVan(session)
            // Trying is what tells whether the adapter can listen at all.
            let canListen = await session.info.supportsMonitoring
            if isHeard || canListen {
                return await setAwake(isHeard, checkingAgainIn: Self.sleepCheckPeriod, session)
            }
        }
        guard let probe = scheduler.wakeProbe else { return Self.sleepProbePeriod }
        return await setAwake(try await isAnswered(probe, in: session), checkingAgainIn: Self.sleepProbePeriod, session)
    }

    /// The adapter may sleep with the van, and the first command after that only wakes it: it gets a
    /// second chance. One that fails twice heard nothing, and nothing is asked.
    private func hearsTheVan(_ session: ElmSession) async throws -> Bool {
        for _ in 0..<2 {
            do {
                return try await !session.listen(for: Self.searchTime).isEmpty
            } catch let error as SessionError where error.leavesAdapterUsable {
                continue
            }
        }
        return false
    }

    private func setAwake(_ isAwake: Bool, checkingAgainIn delay: TimeInterval, _ session: ElmSession) async -> TimeInterval {
        hasConnected = true
        reconnectAttempt = 0
        restartRounds()
        await session.setVanAsleep(!isAwake)
        guard isAwake else {
            phase = .asleep(nextCheck: clock.now().addingTimeInterval(delay))
            setState(.vehicleAsleep)
            return delay
        }
        if case .vehicleAsleep = state { scheduler.forgetSilence() }
        phase = .awake
        setState(.connected(await session.info))
        return 0
    }

    /// Asks one question and publishes the answer.
    private func ask(_ poll: PollScheduler.Poll, in session: ElmSession) async throws {
        guard let ecu = definition.ecu(poll.ecuId) else { return }
        let start = clock.now()
        do {
            let reply = try await session.request(ecu, poll.send)
            scheduler.didAsk(poll, at: start, wasAnswered: true)
            didAnswer(ecu.id)
            publish(reply, to: poll)
        } catch let error as SessionError where error.leavesAdapterUsable {
            scheduler.didAsk(poll, at: start, wasAnswered: false)
            if error.isBrokenAnswer { didAnswer(ecu.id) } else { didNotAnswer(ecu.id) }
        }
    }

    /// Without listening, one question, sent once, is what tells that the van is awake.
    private func isAnswered(_ probe: PollScheduler.Poll, in session: ElmSession) async throws -> Bool {
        guard let ecu = definition.ecu(probe.ecuId) else { return false }
        do {
            _ = try await session.probe(ecu, probe.send)
            return true
        } catch let error as SessionError where error.leavesAdapterUsable {
            return error.isBrokenAnswer
        }
    }

    private func detectLayout(of ecuId: String, in session: ElmSession) async throws {
        guard let ecu = definition.ecu(ecuId) else { return }
        do {
            let layoutId = try await LayoutDetector.detect(ecu) { try await session.request(ecu, $0) }
            didAnswer(ecuId)
            scheduler.setLayout(layoutId, ecuId: ecuId)
            continuation.yield(.layout(ecuId: ecuId, layoutId: layoutId))
        } catch is LayoutDetector.Inconclusive {
            didAnswerUnclearly(ecuId)
        } catch let error as SessionError where error.leavesAdapterUsable {
            if error.isBrokenAnswer { didAnswerUnclearly(ecuId) } else { didNotAnswer(ecuId) }
        }
    }

    private func listen(to frame: BroadcastDefinition, in session: ElmSession) async throws {
        var frames: [CanFrame] = []
        do {
            frames = try await session.listen(to: frame.frame, for: Self.broadcastTime)
        } catch let error as SessionError where error.leavesAdapterUsable {
            // Nothing heard: it is listened to again after its period, not at once.
        }
        scheduler.didListen(to: frame, at: clock.now())
        guard let data = frames.last?.data, let values = frame.decode(data) else { return }
        publish(values.map { reading($0, period: frame.period) })
    }

    private func didAnswer(_ ecuId: String) {
        scheduler.didAnswer(ecuId: ecuId)
        restartRounds()
        if answeredEcus.insert(ecuId).inserted { continuation.yield(.ecuAnswered(ecuId: ecuId)) }
    }

    /// The van is awake, but this computer must be asked the same thing again, less and less often.
    private func didAnswerUnclearly(_ ecuId: String) {
        scheduler.didNotAnswer(ecuId: ecuId, at: clock.now())
        restartRounds()
    }

    private func restartRounds() {
        silentEcus = []
        silentRounds = 0
    }

    /// A round without an answer is over once every computer with something due was asked in vain.
    private func didNotAnswer(_ ecuId: String) {
        let now = clock.now()
        scheduler.didNotAnswer(ecuId: ecuId, at: now)
        silentEcus.insert(ecuId)
        if scheduler.ecusDue(at: now).isSubset(of: silentEcus) {
            silentRounds += 1
            silentEcus = []
        }
    }

    // MARK: Publishing

    private func publish(_ reply: DiagnosticReply, to poll: PollScheduler.Poll) {
        let entries = poll.entries.filter { entry in
            guard let layoutId = entry.layoutId else { return true }
            return scheduler.layouts[entry.ecuId] == .found(layoutId)
        }
        switch reply {
        case .positive(let data):
            let decoded = entries.flatMap { entry in
                (entry.decode(data) ?? []).map { reading($0, period: entry.period) }
            }
            // A length no entry expects is another layout: its bytes mean nothing here.
            publish(decoded.isEmpty ? empty(entries, .invalid, raw: data) : decoded)
        case .negative(let code) where code.meansUnsupported:
            scheduler.isNotSupported(poll)
            publish(empty(entries, .unsupported))
        case .negative: publish(empty(entries, .invalid))
        case .mismatch, .pending: break
        }
    }

    private func publish(_ new: [Reading]) {
        guard !new.isEmpty else { return }
        for reading in new { readings[reading.signalId] = reading }
        var changed = new
        if new.contains(where: { DerivedValues.isInput($0.signalId) }) {
            let derived = derivedReadings()
            for reading in derived { readings[reading.signalId] = reading }
            changed += derived
        }
        continuation.yield(.readings(changed))
    }

    /// The calculated values that changed. One that can no longer be calculated becomes invalid at
    /// once, instead of staying on screen until it is too old.
    private func derivedReadings() -> [Reading] {
        let now = clock.now()
        let calculated = DerivedValues.calculate(from: readings, cells: cells, at: now)
        let ids = Set(calculated.map(\.signalId))
        let lost = DerivedSignal.allCases.filter { !ids.contains($0.id) && readings[$0.id]?.status == .valid }.map { signal in
            Reading(signalId: signal.id, value: nil, text: nil, raw: [], date: now, status: .invalid, lifetime: 0)
        }
        return calculated.filter { readings[$0.signalId] != $0 } + lost
    }

    private func reading(_ decoded: DecodedSignal, period: TimeInterval) -> Reading {
        Reading(
            signalId: decoded.id, value: decoded.value, text: decoded.text, raw: decoded.raw, date: clock.now(),
            status: decoded.isValid ? .valid : .invalid, lifetime: Reading.lifetime(period: period, rate: refreshRate)
        )
    }

    /// Readings that say why there is no value.
    private func empty(_ entries: [RequestDefinition], _ status: Reading.Status, raw: [UInt8] = []) -> [Reading] {
        var seen: Set<String> = []
        return entries.flatMap(\.signals).flatMap(\.readingIds).filter { seen.insert($0).inserted }.map { id in
            Reading(signalId: id, value: nil, text: nil, raw: raw, date: clock.now(), status: status, lifetime: 0)
        }
    }

    // MARK: Waiting

    private func waitWhilePaused() async {
        while isPaused, !isStopped { await idle(nil) }
    }

    /// Waits for the given time, or until something changes when it is nil.
    private func idle(_ duration: TimeInterval?) async {
        if hasNews || isStopped {
            hasNews = false
            return
        }
        idleCount += 1
        let id = idleCount
        let timer = duration.map { duration in
            clock.background { [weak self, clock] in
                guard (try? await clock.sleep(duration)) != nil else { return }
                await self?.endIdle(id)
            }
        }
        defer { timer?.cancel() }
        await withCheckedContinuation { idleWaiter = (id, $0) }
    }

    private func endIdle(_ id: Int) {
        guard idleWaiter?.id == id else { return }
        idleWaiter?.continuation.resume()
        idleWaiter = nil
    }

    private func lookAgain() {
        if let idleWaiter { endIdle(idleWaiter.id) } else { hasNews = true }
    }
}
