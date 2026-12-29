import Foundation

/// Sends one line at a time to the adapter and collects what comes back up to its prompt.
///
/// The adapter gives exactly one prompt per line. The link keeps the two in step, so that a late
/// answer is never taken for the answer to the next line. No line but a reset goes to an adapter
/// known to have restarted: without its settings it would send the bytes to other computers than
/// the one they are meant for.
actor AdapterLink {
    /// What ended a wait.
    private enum Wake {
        case satisfied, timeout, closed
    }

    private struct Waiter {
        let id: Int
        let condition: @Sendable ([UInt8]) -> Bool
        let continuation: CheckedContinuation<Wake, Never>
    }

    private struct Writer {
        let id: Int
        let continuation: CheckedContinuation<Bool, Never>
    }

    /// The complete reset, then the warm one.
    static let resets = ["ATZ", "ATWS"]

    private static let prompt = UInt8(ascii: ">")
    /// Interrupts the adapter. A carriage return would make it repeat its last command.
    private static let interruption: [UInt8] = [UInt8(ascii: " ")]
    private static let drainTime: TimeInterval = 1
    /// How long the rest of a text that came without being asked is waited for.
    private static let unaskedTextTime: TimeInterval = 0.25
    /// A link that takes longer than this for one line is as good as lost.
    private static let writeTimeout: TimeInterval = 5

    private let transport: any AdapterTransport
    private let clock: EngineClock
    private let log: AdapterLog

    private var reader: Task<Void, Never>?
    private var isOpen = false
    private var buffer: [UInt8] = []
    private var logLine: [UInt8] = []
    private var waiter: Waiter?
    private var waitCount = 0
    private var writer: Writer?
    private var writeCount = 0
    /// False when a prompt is still owed, so that the next bytes may belong to an old line, or when
    /// the adapter restarted. Only a reset ends it.
    private(set) var isInStep = true

    init(transport: any AdapterTransport, clock: EngineClock, log: AdapterLog) {
        self.transport = transport
        self.clock = clock
        self.log = log
    }

    // MARK: Opening and closing

    func open() async throws {
        try await transport.open()
        let incoming = await transport.incoming
        isOpen = true
        reader = clock.background { [weak self] in
            for await bytes in incoming { await self?.receive(bytes) }
            await self?.linkEnded()
        }
    }

    func close() async {
        reader?.cancel()
        linkEnded()
        await transport.close()
    }

    private func linkEnded() {
        isOpen = false
        wake(.closed)
        if let writer { finishWriting(writer.id, isWritten: false) }
    }

    // MARK: Exchanges

    /// Sends a line and returns the text up to the prompt.
    ///
    /// Cancelling the caller does not cut the exchange short: the answer is read to its end, or it
    /// would be mistaken for the next one.
    func exchange(_ line: String, timeout: TimeInterval) async throws(SessionError) -> String {
        try await send(line)
        if let reply = try await nextReply(within: timeout) { return reply }
        _ = try await interrupt()
        throw .timeout
    }

    /// Sends a line that makes the adapter write until it is interrupted, and stops as soon as
    /// `condition` holds or the time is up.
    /// - Returns: the text received, and whether the adapter stopped by itself.
    func collect(
        _ line: String,
        for duration: TimeInterval,
        until condition: @escaping @Sendable (String) -> Bool
    ) async throws(SessionError) -> (text: String, endedByItself: Bool) {
        try await send(line)
        let wake = await wait(within: duration) { bytes in
            bytes.contains(Self.prompt) || condition(Self.text(bytes))
        }
        if wake == .closed { throw .disconnected }
        if let reply = takeReply() { return (reply, true) }
        let received = Self.text(buffer)
        return (try await interrupt() ?? received, false)
    }

    /// Waits until the adapter has been quiet for a moment, then forgets what it wrote.
    func settle() async throws(SessionError) {
        for _ in 0..<10 {
            buffer.removeAll()
            switch await wait(within: 0.2, until: { !$0.isEmpty }) {
            case .closed: throw .disconnected
            case .timeout:
                isInStep = true
                return
            case .satisfied: continue
            }
        }
        isInStep = true
    }

    /// Reads on after a reply that was not the one expected, without sending anything.
    func nextReply(within timeout: TimeInterval) async throws(SessionError) -> String? {
        let wake = await wait(within: timeout) { $0.contains(Self.prompt) }
        if wake == .closed { throw .disconnected }
        return takeReply()
    }

    /// Whether the adapter must be reset before the next line, also for what it wrote since the last
    /// one without being asked: its greeting, or something that never came to its prompt.
    func needsReset() async throws(SessionError) -> Bool {
        if isInStep, buffer.contains(where: Self.isVisible) {
            let wake = await wait(within: Self.unaskedTextTime) { bytes in
                bytes.last { $0 > UInt8(ascii: " ") } == Self.prompt
            }
            if wake == .closed { throw .disconnected }
            if wake == .timeout || ElmReplyParser.announcesRestart(Self.text(buffer)) { isInStep = false }
            buffer.removeAll()
        }
        return !isInStep
    }

    private static func isVisible(_ byte: UInt8) -> Bool { byte > UInt8(ascii: " ") && byte != prompt }

    private func send(_ line: String) async throws(SessionError) {
        guard isOpen else { throw .disconnected }
        if !Self.resets.contains(line), try await needsReset() { throw .adapterRestarted }
        buffer.removeAll()
        log.append(line, .sent, at: clock.now())
        try await write(Array(line.utf8) + [UInt8(ascii: "\r")])
    }

    /// Stops the adapter and reads up to its prompt.
    private func interrupt() async throws(SessionError) -> String? {
        log.append(AdapterLog.interruption, .sent, at: clock.now())
        try await write(Self.interruption)
        let reply = try await nextReply(within: Self.drainTime)
        if reply.map(ElmReplyParser.announcesRestart) ?? true { isInStep = false }
        return reply
    }

    /// Writes in a task of its own, so that a cancelled caller cannot leave half a line behind, and
    /// a transport that never returns cannot hold its caller for ever.
    private func write(_ bytes: [UInt8]) async throws(SessionError) {
        guard isOpen else { throw .disconnected }
        writeCount += 1
        let id = writeCount
        let writing = clock.background { [weak self, transport] in
            let isWritten = (try? await transport.write(bytes)) != nil
            await self?.finishWriting(id, isWritten: isWritten)
        }
        let timer = clock.background { [weak self, clock] in
            guard (try? await clock.sleep(Self.writeTimeout)) != nil else { return }
            await self?.finishWriting(id, isWritten: false)
        }
        defer { timer.cancel() }
        guard await withCheckedContinuation({ writer = Writer(id: id, continuation: $0) }) else {
            writing.cancel()
            linkEnded()
            throw .disconnected
        }
    }

    private func finishWriting(_ id: Int, isWritten: Bool) {
        guard let writer, writer.id == id else { return }
        self.writer = nil
        writer.continuation.resume(returning: isWritten)
    }

    // MARK: Receiving

    private func receive(_ bytes: [UInt8]) {
        buffer += bytes
        logLines(bytes)
        if let waiter, waiter.condition(buffer) { wake(.satisfied) }
    }

    private func takeReply() -> String? {
        guard let end = buffer.firstIndex(of: Self.prompt) else { return nil }
        let reply = Self.text(buffer[..<end])
        buffer.removeSubrange(...end)
        return reply
    }

    private func wait(within timeout: TimeInterval, until condition: @escaping @Sendable ([UInt8]) -> Bool) async -> Wake {
        if condition(buffer) { return .satisfied }
        guard isOpen else { return .closed }
        waitCount += 1
        let id = waitCount
        let timer = clock.background { [weak self, clock] in
            guard (try? await clock.sleep(timeout)) != nil else { return }
            await self?.expire(id)
        }
        defer { timer.cancel() }
        return await withCheckedContinuation { waiter = Waiter(id: id, condition: condition, continuation: $0) }
    }

    private func expire(_ id: Int) {
        if waiter?.id == id { wake(.timeout) }
    }

    private func wake(_ reason: Wake) {
        let waiting = waiter
        waiter = nil
        waiting?.continuation.resume(returning: reason)
    }

    private func logLines(_ bytes: [UInt8]) {
        for byte in bytes {
            switch byte {
            case 0: continue
            case Self.prompt, UInt8(ascii: "\r"), UInt8(ascii: "\n"):
                let line = Self.text(logLine).trimmingCharacters(in: .whitespaces)
                logLine.removeAll()
                if !line.isEmpty { log.append(line, .received, at: clock.now()) }
            default: logLine.append(byte)
            }
        }
    }

    private static func text(_ bytes: some Collection<UInt8>) -> String {
        String(decoding: bytes, as: UTF8.self)
    }
}
