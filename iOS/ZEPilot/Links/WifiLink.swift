import Foundation
import Network
import ZEPilotCore

/// An adapter over Wi-Fi: a plain TCP connection.
final class WifiLink: AdapterLink {
    private static let connectionTime = Duration.seconds(15)

    nonisolated let label: String
    private(set) var problem: ConnectionProblem?
    private(set) var incoming: AsyncStream<[UInt8]>

    private let address: String
    private let host: String
    private let port: Int
    private let interface: NWInterface.InterfaceType?
    private var output: AsyncStream<[UInt8]>.Continuation
    private var connection: NWConnection?
    private let connected = Awaited<Void>()

    /// - Parameter interface: the network the adapter is on. Its Wi-Fi has no Internet, so without
    ///   this iOS would look for the adapter over the mobile network.
    init(host: String, port: Int, interface: NWInterface.InterfaceType? = .wifi) {
        self.host = host
        self.port = port
        self.interface = interface
        address = AdapterAddress.text(host: host, port: port)
        label = address
        (incoming, output) = AsyncStream.makeStream()
    }

    func open() async throws {
        close()
        problem = nil
        guard let port = UInt16(exactly: port).flatMap(NWEndpoint.Port.init) else {
            problem = .unreachable(address: address)
            throw ConnectionProblem.unreachable(address: address)
        }
        let options = NWProtocolTCP.Options()
        // Each request is a few bytes: waiting to fill a packet would slow every answer.
        options.noDelay = true
        let parameters = NWParameters(tls: nil, tcp: options)
        if let interface { parameters.requiredInterfaceType = interface }
        let connection = NWConnection(host: NWEndpoint.Host(host), port: port, using: parameters)
        self.connection = connection
        (incoming, output) = AsyncStream.makeStream()
        connection.stateUpdateHandler = { [weak self, weak connection] state in
            MainActor.assumeIsolated { self?.didChange(to: state, of: connection) }
        }
        do {
            try await connected.value(within: Self.connectionTime) { connection.start(queue: .main) }
        } catch {
            let isDenied = connection.currentPath?.unsatisfiedReason == .localNetworkDenied
            problem = isDenied ? .localNetworkDenied : .unreachable(address: address)
            close()
            throw error
        }
        receive(from: connection)
    }

    func write(_ bytes: [UInt8]) async throws {
        guard let connection, connection.state == .ready else { throw SessionError.disconnected }
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, any Error>) in
            connection.send(content: Data(bytes), completion: .contentProcessed { error in
                continuation.resume(with: error.map { .failure($0) } ?? .success(()))
            })
        }
    }

    func close() {
        connection?.stateUpdateHandler = nil
        connection?.cancel()
        connection = nil
        connected.resolve(.failure(SessionError.disconnected))
        output.finish()
    }

    private func didChange(to state: NWConnection.State, of connection: NWConnection?) {
        guard let connection, connection === self.connection else { return }
        switch state {
        case .ready: connected.resolve(.success(()))
        // Nobody listens at this port. Other waits may still end well, for example once the owner
        // allows the local network.
        case .waiting(.posix(.ECONNREFUSED)), .failed, .cancelled:
            connected.resolve(.failure(SessionError.disconnected))
            output.finish()
        case .setup, .preparing, .waiting: break
        @unknown default: break
        }
    }

    private func receive(from connection: NWConnection) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self, weak connection] data, _, isComplete, error in
            MainActor.assumeIsolated {
                guard let self, let connection, connection === self.connection else { return }
                if let data, !data.isEmpty { self.output.yield(Array(data)) }
                if isComplete || error != nil {
                    self.output.finish()
                } else {
                    self.receive(from: connection)
                }
            }
        }
    }
}

enum AdapterAddress {
    static func text(host: String, port: Int) -> String { "\(host):\(port)" }

    /// Nil unless the address and the port can exist.
    static func parse(host: String, port: String) -> (host: String, port: Int)? {
        let host = host.trimmingCharacters(in: .whitespaces)
        guard !host.isEmpty, !host.contains(where: \.isWhitespace),
              let port = Int(port.trimmingCharacters(in: .whitespaces)), (1...65535).contains(port) else { return nil }
        return (host, port)
    }
}
