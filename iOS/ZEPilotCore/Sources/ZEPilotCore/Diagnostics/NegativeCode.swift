/// Why a computer refused a request (ISO 14229).
public enum NegativeCode: Hashable, Sendable {
    case generalReject
    case serviceNotSupported
    case subFunctionNotSupported
    case incorrectMessageLengthOrInvalidFormat
    case responseTooLong
    case busyRepeatRequest
    case conditionsNotCorrect
    case requestSequenceError
    case requestOutOfRange
    case securityAccessDenied
    case invalidKey
    case exceededNumberOfAttempts
    case requiredTimeDelayNotExpired
    case generalProgrammingFailure
    case requestCorrectlyReceivedResponsePending
    case subFunctionNotSupportedInActiveSession
    case serviceNotSupportedInActiveSession
    case other(UInt8)

    private static let named: [NegativeCode] = [
        .generalReject, .serviceNotSupported, .subFunctionNotSupported, .incorrectMessageLengthOrInvalidFormat,
        .responseTooLong, .busyRepeatRequest, .conditionsNotCorrect, .requestSequenceError, .requestOutOfRange,
        .securityAccessDenied, .invalidKey, .exceededNumberOfAttempts, .requiredTimeDelayNotExpired,
        .generalProgrammingFailure, .requestCorrectlyReceivedResponsePending,
        .subFunctionNotSupportedInActiveSession, .serviceNotSupportedInActiveSession,
    ]

    public init(_ value: UInt8) {
        self = Self.named.first { $0.value == value } ?? .other(value)
    }

    public var value: UInt8 {
        switch self {
        case .generalReject: 0x10
        case .serviceNotSupported: 0x11
        case .subFunctionNotSupported: 0x12
        case .incorrectMessageLengthOrInvalidFormat: 0x13
        case .responseTooLong: 0x14
        case .busyRepeatRequest: 0x21
        case .conditionsNotCorrect: 0x22
        case .requestSequenceError: 0x24
        case .requestOutOfRange: 0x31
        case .securityAccessDenied: 0x33
        case .invalidKey: 0x35
        case .exceededNumberOfAttempts: 0x36
        case .requiredTimeDelayNotExpired: 0x37
        case .generalProgrammingFailure: 0x72
        case .requestCorrectlyReceivedResponsePending: 0x78
        case .subFunctionNotSupportedInActiveSession: 0x7E
        case .serviceNotSupportedInActiveSession: 0x7F
        case .other(let value): value
        }
    }

    /// The name in the standard, or nil for a code it leaves to the manufacturer.
    public var name: String? {
        if case .other = self { nil } else { String(describing: self) }
    }

    /// The computer does not know this request: asking again on this connection is useless.
    var meansUnsupported: Bool {
        switch self {
        case .serviceNotSupported, .subFunctionNotSupported, .requestOutOfRange, .serviceNotSupportedInActiveSession: true
        default: false
        }
    }
}
