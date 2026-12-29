import Foundation
@testable import ZEPilotCore

/// The demo van, except for a few lines answered by the test: a refusal, a cut answer, a lost link.
actor InterceptingTransport: AdapterTransport {
    nonisolated let label = "Intercepting"
    private(set) var incoming: AsyncStream<[UInt8]>
    private var output: AsyncStream<[UInt8]>.Continuation
    private let adapter: SimulatedAdapter
    private let clock: EngineClock
    /// The text for a line, or nil to break the link.
    private let replies: [String: String?]
    private var line = ""

    init(_ adapter: SimulatedAdapter, clock: EngineClock, replies: [String: String?]) {
        self.adapter = adapter
        self.clock = clock
        self.replies = replies
        (incoming, output) = AsyncStream.makeStream()
    }

    func open() async throws {
        await adapter.open()
        let source = await adapter.incoming
        _ = clock.background { [output] in
            for await bytes in source { output.yield(bytes) }
            output.finish()
        }
    }

    func write(_ bytes: [UInt8]) async throws {
        line += String(decoding: bytes, as: UTF8.self)
        guard line.last == "\r", let reply = replies[String(line.dropLast())] else {
            if line.last == "\r" || line == " " { line = "" }
            return try await adapter.write(bytes)
        }
        line = ""
        guard let reply else { return await close() }
        output.yield(Array((reply + "\r\r>").utf8))
    }

    func close() async {
        await adapter.close()
        output.finish()
    }
}

extension Harness {
    /// The same van behind an adapter whose answers to a few lines are given by the test.
    func intercepting(_ replies: [String: String?]) async throws -> ElmSession {
        let transport = InterceptingTransport(adapter, clock: time.clock, replies: replies)
        let session = ElmSession(transport: transport, definition: definition, clock: time.clock)
        try await session.open()
        try await session.initialize()
        return session
    }
}
