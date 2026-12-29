/// What the adapter wrote before its prompt.
public enum ElmReply: Hashable, Sendable {
    case frames([CanFrame])
    /// A message the adapter put together by itself, without the CAN ids.
    case payload([UInt8])
    /// Lines that are not frames, such as the answers to AT commands.
    case text([String])
    case failure(ElmFailure)
}

/// The errors of ELM327 and STN adapters.
public enum ElmFailure: String, Error, Hashable, Sendable {
    case noData, canError, busInitError, busBusy, busError, feedbackError, dataError, bufferFull, stopped
    case unableToConnect, lowVoltageReset, activityAlert, lowPowerAlert, internalError, rxError
    case flowControlTimeout, outOfMemory, uartOverflow
    /// The adapter does not know the command.
    case unknownCommand
    /// The adapter introduced itself without being asked: it restarted and lost its settings.
    case adapterRestarted

    /// Texts are compared without spaces, because some copies leave them out.
    private static let texts: [(text: String, failure: ElmFailure)] = [
        ("NODATA", .noData),
        ("CANERROR", .canError),
        ("BUSBUSY", .busBusy),
        ("BUSERROR", .busError),
        ("FBERROR", .feedbackError),
        ("DATAERROR", .dataError),
        ("BUFFERFULL", .bufferFull),
        ("STOPPED", .stopped),
        ("UNABLETOCONNECT", .unableToConnect),
        ("LVRESET", .lowVoltageReset),
        ("ACTALERT", .activityAlert),
        ("LPALERT", .lowPowerAlert),
        ("<RXERROR", .rxError),
        ("FCRXTIMEOUT", .flowControlTimeout),
        ("OUTOFMEMORY", .outOfMemory),
        ("UARTRXOVERFLOW", .uartOverflow),
    ]

    /// `line` is in upper case, without spaces.
    init?(line: String) {
        if let match = Self.texts.first(where: { line.contains($0.text) }) {
            self = match.failure
        } else if line.contains("BUSINIT"), line.contains("ERROR") {
            self = .busInitError
        } else if line.contains(/ERR[0-9]{2}/) {
            self = .internalError
        } else if line.hasSuffix("?") {
            self = .unknownCommand
        } else {
            return nil
        }
    }

    /// The adapter lost its settings, or is in a state that only a reset ends.
    var needsNewInitialization: Bool {
        switch self {
        case .adapterRestarted, .lowVoltageReset, .internalError: true
        default: false
        }
    }

    /// Worth asking the same thing again once: the next try may well work.
    var isWorthRetrying: Bool {
        switch self {
        case .noData, .canError, .bufferFull, .dataError: true
        default: false
        }
    }
}
