import Foundation
import Synchronization

public enum ClearError: Error, Hashable, Sendable {
    /// How to clear this computer is not known.
    case notOffered(ecuId: String)
    /// The checks are too old: do them again.
    case expired
    /// Each authorization serves once.
    case alreadyUsed
    /// The adapter was connected again since the checks.
    case otherConnection
    /// The speed is not zero any more, or cannot be read.
    case vanMayBeMoving
}

/// One condition checked before clearing.
public struct ClearCheck: Hashable, Sendable {
    public enum Outcome: Hashable, Sendable {
        case passed
        /// The van answered another value than those accepted.
        case failed(value: Double)
        /// The van did not say: that is not good enough.
        case unknown
    }

    public let signalId: String
    public let outcome: Outcome
}

public struct ClearPreparation: Sendable {
    public let ecuId: String
    public let checks: [ClearCheck]
    /// Exists only when every check passed.
    public let authorization: ClearAuthorization?
}

/// The right to clear one computer, once, within 30 seconds of the checks. Only `FaultClearer` can
/// make one.
public struct ClearAuthorization: Sendable {
    private final class Ticket: Sendable {
        let isUsed = Mutex(false)
    }

    public let ecuId: String
    public let date: Date
    fileprivate let layoutId: String?
    fileprivate let session: ElmSession
    private let ticket = Ticket()

    fileprivate init(ecuId: String, layoutId: String?, date: Date, session: ElmSession) {
        self.ecuId = ecuId
        self.layoutId = layoutId
        self.date = date
        self.session = session
    }

    /// Whether this is the first use. Copies share the answer.
    fileprivate func use() -> Bool {
        ticket.isUsed.withLock { isUsed in
            defer { isUsed = true }
            return !isUsed
        }
    }
}

public struct ClearResult: Hashable, Sendable {
    /// The computer confirmed. When it did not, `remaining` tells what it still holds.
    public let accepted: Bool
    public let refusal: NegativeCode?
    public let remaining: EcuScanResult

    /// For a clearing that was cut short: nothing is known of what the computer still holds.
    public static let unconfirmed = ClearResult(accepted: false, refusal: nil, remaining: .noAnswer)
}

/// Clears the fault codes of one computer: the only thing the app ever changes in the van.
///
/// It takes two steps, `prepare` then `clear`, so that the owner confirms in between. Use both
/// inside `VehicleMonitor.exclusive`.
public struct FaultClearer: Sendable {
    public static let authorizationLifetime: TimeInterval = 30

    private let session: ElmSession
    private let definition: VehicleDefinition
    private let clock: EngineClock
    private let reader: FaultReader
    private let values: FreshValueReader

    public init(session: ElmSession, definition: VehicleDefinition, clock: EngineClock = .system) {
        self.session = session
        self.definition = definition
        self.clock = clock
        reader = FaultReader(session: session, definition: definition, clock: clock)
        values = FreshValueReader(session: session, definition: definition)
    }

    /// Asks the van now whether it is safe: parked, not charging, lever in P or N.
    public func prepare(_ ecu: EcuDefinition) async throws -> ClearPreparation {
        // Without a clear answer about its version, how to clear this computer is not known either.
        guard case .answered(let layoutId) = try await reader.findLayout(of: ecu) else {
            throw SessionError.adapter(.noData)
        }
        guard ecu.faults(layout: layoutId)?.clear != nil else { throw ClearError.notOffered(ecuId: ecu.id) }
        var checks: [ClearCheck] = []
        for check in definition.clearChecks { checks.append(try await run(check)) }
        let isSafe = !checks.isEmpty && checks.allSatisfy { $0.outcome == .passed }
        return ClearPreparation(
            ecuId: ecu.id, checks: checks,
            authorization: isSafe
                ? ClearAuthorization(ecuId: ecu.id, layoutId: layoutId, date: clock.now(), session: session)
                : nil
        )
    }

    /// Clears the codes, then reads what remains. The request is sent once and never repeated. When the
    /// task is cancelled before it left, it is not sent and `CancellationError` is thrown.
    public func clear(_ authorization: ClearAuthorization) async throws -> ClearResult {
        guard authorization.session === session else { throw ClearError.otherConnection }
        guard authorization.use() else { throw ClearError.alreadyUsed }
        let age = clock.now().timeIntervalSince(authorization.date)
        guard (0...Self.authorizationLifetime).contains(age) else { throw ClearError.expired }
        guard let ecu = definition.ecu(authorization.ecuId),
              let bytes = ecu.faults(layout: authorization.layoutId)?.clear else {
            throw ClearError.notOffered(ecuId: authorization.ecuId)
        }
        let request = try definition.policy.clearRequest(bytes, ecu: ecu.id)
        // The van may have moved since the checks.
        guard let speedCheck = definition.clearChecks.first(where: { $0.signalId == KnownSignal.speed }),
              try await run(speedCheck).outcome == .passed else { throw ClearError.vanMayBeMoving }

        var accepted = false
        var refusal: NegativeCode?
        do {
            switch try await session.clearFaults(request, on: ecu) {
            case .positive: accepted = true
            case .negative(let code): refusal = code
            case .mismatch, .pending: break
            }
        } catch is SessionError {
            // The codes may be gone, even if the link broke, or the adapter restarted before it
            // could be sent. Not sent again: reading the faults tells whether it worked, and failing
            // to read them is part of the result.
        }
        let remaining = try? await reader.read(ecu, layout: authorization.layoutId)
        return ClearResult(accepted: accepted, refusal: refusal, remaining: remaining ?? .noAnswer)
    }

    private func run(_ check: ClearCheckDefinition) async throws -> ClearCheck {
        guard let value = try await values.read(check.signalId) else {
            return ClearCheck(signalId: check.signalId, outcome: .unknown)
        }
        return ClearCheck(signalId: check.signalId, outcome: check.accepted.contains(value) ? .passed : .failed(value: value))
    }
}
