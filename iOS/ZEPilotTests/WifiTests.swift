import Foundation
import Network
import Testing
import ZEPilotCore
@testable import ZEPilot

struct WifiTests {
    @Test func readsAnAddress() {
        #expect(AdapterAddress.parse(host: " 192.168.0.10 ", port: "35000")?.host == "192.168.0.10")
        #expect(AdapterAddress.parse(host: "wican.local", port: "3333")?.port == 3333)
        for (host, port) in [("", "35000"), ("a b", "35000"), ("10.0.0.1", "0"), ("10.0.0.1", "65536"), ("10.0.0.1", "x")] {
            #expect(AdapterAddress.parse(host: host, port: port) == nil)
        }
    }

    @Test func showsEachAddressOnce() throws {
        let catalog = try VehicleLibrary.load().adapters
        let addresses = WifiAddress.all(in: catalog)
        #expect(Set(addresses.map(\.id)).count == addresses.count)
        #expect(addresses.reduce(0) { $0 + $1.names.count } == catalog.wifi.count)
        #expect(addresses.first?.id == "192.168.0.10:35000")
    }

    /// The whole way through a real socket, with the simulated adapter at the other end.
    @Test func talksThroughASocket() async throws {
        let library = try VehicleLibrary.load()
        let van = SimulatedVan(definition: library.definition, variant: .ze33, scenario: .parked)
        let server = try AdapterServer(adapter: SimulatedAdapter(van: van))
        let port = try await server.start()
        let link = WifiLink(host: "127.0.0.1", port: Int(port), interface: nil)
        let session = ElmSession(transport: link, definition: library.definition)
        try await session.open()
        let info = try await session.initialize()
        #expect(info.elmVersion.contains("ELM327"))
        let ecu = try #require(library.definition.ecu("evc"))
        guard case .positive(let data) = try await session.request(ecu, [0x22, 0x20, 0x02]) else {
            Issue.record("No answer")
            return
        }
        #expect(data.count == 2)
        await session.close()
        server.stop()
    }

    @Test func saysWhenNothingAnswers() async throws {
        // A port that was just free: nobody listens there any more.
        let library = try VehicleLibrary.load()
        let van = SimulatedVan(definition: library.definition, variant: .ze33, scenario: .parked)
        let server = try AdapterServer(adapter: SimulatedAdapter(van: van))
        let port = Int(try await server.start())
        server.stop()
        try await Task.sleep(for: .milliseconds(200))
        let link = WifiLink(host: "127.0.0.1", port: port, interface: nil)
        await #expect(throws: (any Error).self) { try await link.open() }
        #expect(link.problem == .unreachable(address: "127.0.0.1:\(port)"))
    }
}

/// A Wi-Fi adapter on this machine.
private final class AdapterServer {
    private let adapter: SimulatedAdapter
    private let listener: NWListener
    private var connection: NWConnection?

    init(adapter: SimulatedAdapter) throws {
        self.adapter = adapter
        listener = try NWListener(using: .tcp, on: .any)
    }

    func start() async throws -> UInt16 {
        let (states, reporter) = AsyncStream.makeStream(of: NWListener.State.self)
        listener.stateUpdateHandler = { reporter.yield($0) }
        listener.newConnectionHandler = { [weak self] connection in
            MainActor.assumeIsolated { self?.accept(connection) }
        }
        listener.start(queue: .main)
        for await state in states {
            switch state {
            case .ready: return try #require(listener.port?.rawValue)
            case .failed(let error): throw error
            default: break
            }
        }
        throw CancellationError()
    }

    func stop() {
        connection?.cancel()
        listener.cancel()
    }

    private func accept(_ connection: NWConnection) {
        self.connection = connection
        connection.start(queue: .main)
        Task {
            await adapter.open()
            for await bytes in await adapter.incoming { connection.send(content: Data(bytes), completion: .idempotent) }
        }
        receive(on: connection)
    }

    private func receive(on connection: NWConnection) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 1024) { [weak self] data, _, isComplete, _ in
            MainActor.assumeIsolated {
                guard let self, let data, !isComplete else { return }
                // Without an answer, the test fails by itself.
                Task { try? await self.adapter.write([UInt8](data)) }
                self.receive(on: connection)
            }
        }
    }
}
