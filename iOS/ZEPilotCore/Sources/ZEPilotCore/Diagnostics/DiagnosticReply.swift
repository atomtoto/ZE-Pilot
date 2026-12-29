/// What a computer answered to a request.
public enum DiagnosticReply: Hashable, Sendable {
    /// The data after the echo of the service and identifier.
    case positive([UInt8])
    case negative(NegativeCode)
    /// Something else than the answer to this request.
    case mismatch
    /// The computer asked for more time and has not answered yet.
    case pending

    private static let negativeResponse: UInt8 = 0x7F
    private static let positiveOffset: UInt8 = 0x40

    /// Finds the answer to `request` among the messages received.
    public static func interpret(_ messages: [[UInt8]], request: [UInt8]) -> DiagnosticReply {
        guard let service = request.first else { return .mismatch }
        let echo = [service &+ positiveOffset] + request.dropFirst().prefix(identifierLength(of: service))
        var isPending = false
        for message in messages {
            if message.starts(with: echo) {
                return .positive(Array(message.dropFirst(echo.count)))
            }
            if message.count >= 3, message[0] == negativeResponse, message[1] == service {
                let code = NegativeCode(message[2])
                if code != .requestCorrectlyReceivedResponsePending { return .negative(code) }
                isPending = true
            }
        }
        return isPending ? .pending : .mismatch
    }

    /// How many bytes after the service come back in the answer.
    private static func identifierLength(of service: UInt8) -> Int {
        switch service {
        case 0x02, 0x22: 2
        case 0x01, 0x09, 0x19, 0x1A, 0x21: 1
        default: 0
        }
    }
}
