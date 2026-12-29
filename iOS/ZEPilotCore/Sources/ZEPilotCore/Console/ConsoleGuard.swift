import Foundation

public enum ConsoleRefusal: Hashable, Sendable {
    case empty
    /// Not hex, or half a byte is missing.
    case notHex
    /// More than one CAN frame can carry.
    case tooLong
    case writesToTheVan(service: UInt8)
    /// The command would change the settings the app relies on.
    case changesTheAdapter(command: String)
}

/// Decides what the owner may type in the console: questions, never changes.
public struct ConsoleGuard: Sendable {
    /// A command that only asks the adapter about itself. Only `ConsoleGuard` can make one.
    public struct AdapterCommand: Hashable, Sendable {
        public let text: String

        fileprivate init(text: String) {
            self.text = text
        }
    }

    public enum Check: Hashable, Sendable {
        case adapterCommand(AdapterCommand)
        /// Bytes to give to `ElmSession.request`, which checks them again.
        case vehicleRequest([UInt8])
        case refused(ConsoleRefusal)
    }

    public static let allowedCommands: Set<String> = [
        "ATI", "AT@1", "AT@2", "ATRV", "ATDP", "ATDPN", "ATIGN", "STI", "STDI", "STMFR", "STSN", "STVR",
    ]

    private let policy: RequestPolicy

    public init(policy: RequestPolicy) {
        self.policy = policy
    }

    public func check(_ text: String) -> Check {
        let command = text.filter { !$0.isWhitespace }.uppercased()
        guard !command.isEmpty else { return .refused(.empty) }
        if ElmReplyParser.isAdapterCommand(command) {
            return Self.allowedCommands.contains(command)
                ? .adapterCommand(AdapterCommand(text: command))
                : .refused(.changesTheAdapter(command: command))
        }
        guard let bytes = Hex.bytes(command) else { return .refused(.notHex) }
        do {
            try policy.validateRead(bytes)
            return .vehicleRequest(bytes)
        } catch {
            switch error {
            case .tooLong: return .refused(.tooLong)
            case .notReadOnly(let service): return .refused(.writesToTheVan(service: service))
            case .empty, .clearNotAllowed: return .refused(.empty)
            }
        }
    }
}
