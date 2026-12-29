import Foundation

/// Why the adapter or the van gave no usable answer.
public enum SessionError: Error, Hashable, Sendable {
    /// The link to the adapter is closed or lost.
    case disconnected
    /// The adapter did not finish its answer in time.
    case timeout
    /// The adapter gives no sign of life, even after a reset.
    case adapterSilent
    /// The adapter restarted by itself. It is set up again before the next command.
    case adapterRestarted
    /// The adapter refuses a command the app cannot do without.
    case adapterUnsupported(command: String)
    /// The adapter reported an error instead of an answer.
    case adapter(ElmFailure)
    /// The answer of the computer is cut or damaged.
    case brokenReply(IsoTpError)
    /// The van's network is silent: nothing was sent, so as not to wake it.
    case vehicleAsleep

    /// Only this exchange failed: the next question may still be asked.
    var leavesAdapterUsable: Bool {
        switch self {
        case .timeout, .adapterRestarted, .adapter, .brokenReply: true
        case .disconnected, .adapterSilent, .adapterUnsupported, .vehicleAsleep: false
        }
    }

    /// The computer did answer, but part of it was lost on the way.
    var isBrokenAnswer: Bool {
        switch self {
        case .brokenReply, .adapter(.bufferFull), .adapter(.dataError), .adapter(.rxError), .adapter(.flowControlTimeout): true
        default: false
        }
    }

    /// No answer, or one that did not come whole.
    var isEmptyOrCut: Bool {
        switch self {
        case .adapter(.noData), .adapter(.dataError), .brokenReply: true
        default: false
        }
    }

    var isWorthRetrying: Bool {
        switch self {
        case .adapter(let failure): failure.isWorthRetrying
        case .brokenReply: true
        default: false
        }
    }
}
