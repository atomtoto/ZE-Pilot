import Foundation
import ZEPilotCore

/// An adapter the owner can connect to.
enum AdapterChoice: Hashable, Codable {
    case bluetooth(id: UUID, name: String)
    case wifi(host: String, port: Int)
    /// The simulated van.
    case demo(DemoScenario)

    var isDemo: Bool {
        if case .demo = self { true } else { false }
    }
}

/// Why there is no connection, in terms of what the owner can do about it.
enum ConnectionProblem: Error, Hashable {
    case bluetoothOff, bluetoothDenied, bluetoothMissing
    case localNetworkDenied
    /// Nothing answers at this Wi-Fi address.
    case unreachable(address: String)
    case silent
    case notAnAdapter
    case unsupported(command: String)
    case lost
}
