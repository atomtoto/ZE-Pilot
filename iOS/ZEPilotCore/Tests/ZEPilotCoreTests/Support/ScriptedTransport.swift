import Foundation
@testable import ZEPilotCore

/// An adapter that answers what the test tells it to, to play rare failures exactly.
actor ScriptedTransport: AdapterTransport {
    struct Reply: Sendable {
        var text: String
        /// Seconds before the text comes.
        var delay: TimeInterval = 0
        var closes = false

        static func text(_ text: String, after delay: TimeInterval = 0) -> Reply { Reply(text: text, delay: delay) }
        /// The usual end of an answer.
        static func line(_ text: String) -> Reply { Reply(text: text + "\r\r>") }
        static let silence = Reply(text: "")
        static let hangUp = Reply(text: "", closes: true)
    }

    nonisolated let label = "Scripted"
    private(set) var incoming: AsyncStream<[UInt8]>
    private var output: AsyncStream<[UInt8]>.Continuation
    /// The lines received, and `" "` for each interruption.
    private(set) var received: [String] = []
    private var line = ""
    private let clock: EngineClock
    private let interruption: Reply
    private let script: @Sendable (String, Int) -> Reply

    /// - Parameters:
    ///   - interruption: what a lone space gives.
    ///   - script: the reply to a line, given how many times that line came before.
    init(clock: EngineClock, interruption: Reply = .line("STOPPED"), script: @escaping @Sendable (String, Int) -> Reply) {
        self.clock = clock
        self.interruption = interruption
        self.script = script
        (incoming, output) = AsyncStream.makeStream()
    }

    func open() {
        (incoming, output) = AsyncStream.makeStream()
    }

    func close() { output.finish() }

    func write(_ bytes: [UInt8]) {
        for character in String(decoding: bytes, as: UTF8.self) {
            if character == "\r" {
                let command = line
                line = ""
                let count = received.count { $0 == command }
                received.append(command)
                send(script(command, count))
            } else if character == " ", line.isEmpty {
                received.append(" ")
                send(interruption)
            } else {
                line.append(character)
            }
        }
    }

    private func send(_ reply: Reply) {
        if reply.closes { return output.finish() }
        guard !reply.text.isEmpty else { return }
        guard reply.delay > 0 else { return deliver(reply.text) }
        _ = clock.background { [clock] in
            try? await clock.sleep(reply.delay)
            await self.deliver(reply.text)
        }
    }

    private func deliver(_ text: String) { output.yield(Array(text.utf8)) }

    /// An ordinary adapter in a van where no computer answers.
    static func ordinary(_ command: String) -> Reply {
        switch command {
        case "ATZ", "ATWS", "ATI": .line("ELM327 v1.5")
        case "ATRV": .line("12.6V")
        case "AT@1", "STI", "STDI": .line("?")
        case _ where command.hasPrefix("AT") && command != "ATMA": .line("OK")
        default: .line("NO DATA")
        }
    }
}

extension ElmSession {
    /// A session with an adapter that answers what the test tells it to.
    static func scripted(
        _ time: VirtualTime,
        interruption: ScriptedTransport.Reply = .line("STOPPED"),
        script: @escaping @Sendable (String, Int) -> ScriptedTransport.Reply
    ) -> ElmSession {
        let transport = ScriptedTransport(clock: time.clock, interruption: interruption, script: script)
        return ElmSession(transport: transport, definition: .kangoo, clock: time.clock)
    }
}

/// A link that at some point takes no more bytes, without saying that it is lost.
actor StuckTransport: AdapterTransport {
    nonisolated let label = "Stuck"
    private let transport: ScriptedTransport
    private var isStuck = false

    init(_ transport: ScriptedTransport) { self.transport = transport }

    var incoming: AsyncStream<[UInt8]> { get async { await transport.incoming } }

    func open() async throws { await transport.open() }

    func write(_ bytes: [UInt8]) async throws {
        if isStuck { try await Task.sleep(for: .seconds(3600)) }
        await transport.write(bytes)
    }

    func close() async { await transport.close() }
    func getStuck() { isStuck = true }
}
