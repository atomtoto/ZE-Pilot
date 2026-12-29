import Foundation

/// An adapter without hardware, with a demo van behind it. The app uses it for its demo mode, and
/// the tests use its quirks to play the adapters met in the wild.
public actor SimulatedAdapter: AdapterTransport {
    public struct Quirks: Sendable {
        /// Commands answered with `?`, by their beginning.
        public var refusedCommands: Set<String> = []
        /// Puts spaces between bytes, even when told not to.
        public var insertSpaces = false
        /// Repeats each command, even when told not to.
        public var echo = false
        /// How many long answers lose their last frame.
        public var dropConsecutiveFrame = 0
        /// Cuts the text in pieces of this size, as Bluetooth does.
        public var chunkSize: Int?
        /// Seconds before each answer.
        public var latency: TimeInterval = 0
        /// The link breaks after this many commands.
        public var disconnectAfter: Int?

        public init() {}
    }

    private static let timeBetweenBroadcasts: TimeInterval = 0.1

    public nonisolated let label: String
    public private(set) var incoming: AsyncStream<[UInt8]>

    private let clock: EngineClock
    private let quirks: Quirks
    private var van: SimulatedVan
    private var emulator: ElmEmulator
    private var output: AsyncStream<[UInt8]>.Continuation
    private var isOpen = false
    private var line: [UInt8] = []
    private var lastLine = ""
    private var commandCount = 0
    private var scenarioStart: Date?
    /// The answer on its way or the monitoring under way, which any character interrupts.
    private var activity: Task<Void, Never>?

    public init(van: SimulatedVan, label: String = "Demo", quirks: Quirks = Quirks(), clock: EngineClock = .system) {
        self.van = van
        self.label = label
        self.quirks = quirks
        self.clock = clock
        emulator = ElmEmulator()
        emulator.refusedCommands = quirks.refusedCommands
        emulator.alwaysInsertsSpaces = quirks.insertSpaces
        emulator.alwaysEchoes = quirks.echo
        emulator.longAnswersToCut = quirks.dropConsecutiveFrame
        (incoming, output) = AsyncStream.makeStream()
    }

    public var scenario: DemoScenario { van.scenario }

    /// Starts another scenario from its beginning.
    public func change(to scenario: DemoScenario) {
        van.change(to: scenario)
        scenarioStart = clock.now()
    }

    // MARK: AdapterTransport

    public func open() {
        endActivity()
        output.finish()
        (incoming, output) = AsyncStream.makeStream()
        line = []
        commandCount = 0
        isOpen = true
        if scenarioStart == nil { scenarioStart = clock.now() }
    }

    public func close() {
        endActivity()
        isOpen = false
        output.finish()
    }

    public func write(_ bytes: [UInt8]) throws {
        for byte in bytes {
            guard isOpen else { throw SessionError.disconnected }
            if activity != nil {
                endActivity()
                send("STOPPED" + emulator.lineEnd + prompt)
            } else if byte == UInt8(ascii: "\r") {
                runLine()
            } else {
                line.append(byte)
            }
        }
    }

    // MARK: Behaviour

    private var prompt: String { emulator.lineEnd + ">" }

    private var time: TimeInterval {
        scenarioStart.map { clock.now().timeIntervalSince($0) } ?? 0
    }

    private func runLine() {
        let typed = String(decoding: line, as: UTF8.self)
        line = []
        let command = typed.filter { !$0.isWhitespace }.uppercased()
        // An empty line repeats the last command.
        if !command.isEmpty { lastLine = command }
        commandCount += 1
        if let limit = quirks.disconnectAfter, commandCount > limit { return close() }

        let echo = emulator.echoes ? typed + emulator.lineEnd : ""
        switch emulator.run(lastLine, van: &van, at: time) {
        case .lines(let lines):
            answer(echo + lines.map { $0 + emulator.lineEnd }.joined() + prompt)
        case .monitor:
            send(echo)
            activity = clock.background { [weak self] in await self?.monitor() }
        }
    }

    private func answer(_ text: String) {
        guard quirks.latency > 0 else { return send(text) }
        activity = clock.background { [weak self, clock, quirks] in
            guard (try? await clock.sleep(quirks.latency)) != nil else { return }
            await self?.finish(with: text)
        }
    }

    private func finish(with text: String) {
        // Interrupted in the meantime: the answer is lost, as with a real adapter.
        guard !Task.isCancelled, activity != nil else { return }
        activity = nil
        send(text)
    }

    private func monitor() async {
        while (try? await clock.sleep(Self.timeBetweenBroadcasts)) != nil, !Task.isCancelled {
            for line in emulator.monitorLines(van: van, at: time) { send(line + emulator.lineEnd) }
        }
    }

    private func endActivity() {
        activity?.cancel()
        activity = nil
    }

    private func send(_ text: String) {
        guard !text.isEmpty else { return }
        let bytes = Array(text.utf8)
        let size = quirks.chunkSize.map { max(1, $0) } ?? bytes.count
        for start in stride(from: 0, to: bytes.count, by: size) {
            output.yield(Array(bytes[start..<min(bytes.count, start + size)]))
        }
    }
}
