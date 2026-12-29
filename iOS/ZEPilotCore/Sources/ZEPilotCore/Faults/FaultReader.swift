import Foundation

/// What reading the faults of one computer gave.
public enum EcuScanResult: Hashable, Sendable {
    case faults([Fault])
    case none
    case noAnswer
    case refused(NegativeCode)
    /// The answer does not have a known form.
    case unreadable
}

public struct ScanProgress: Hashable, Sendable {
    /// Computers already read.
    public let done: Int
    public let total: Int
    /// The one being read.
    public let ecuId: String
}

/// Reads the fault codes. Use it inside `VehicleMonitor.exclusive`, so that the polling waits.
public struct FaultReader: Sendable {
    private let session: ElmSession
    private let definition: VehicleDefinition
    private let clock: EngineClock

    public init(session: ElmSession, definition: VehicleDefinition, clock: EngineClock = .system) {
        self.session = session
        self.definition = definition
        self.clock = clock
    }

    /// Reads every computer in turn. One that fails never stops the others; only a lost adapter or
    /// a cancelled task does.
    /// - Parameter isDemo: whether the van is simulated, which the report then says.
    public func scan(
        variant: VehicleVariant,
        isDemo: Bool = false,
        onProgress: @Sendable (ScanProgress) -> Void = { _ in }
    ) async throws -> FaultReport {
        let date = clock.now()
        let ecus = definition.ecus.filter { ecu in ecu.faults != nil || ecu.layouts.contains { $0.faults != nil } }
        var entries: [FaultReport.Entry] = []
        for (index, ecu) in ecus.enumerated() {
            onProgress(ScanProgress(done: index, total: ecus.count, ecuId: ecu.id))
            entries.append(FaultReport.Entry(ecu: ecu, result: try await read(ecu)))
        }
        let odometer = try await FreshValueReader(session: session, definition: definition).read(KnownSignal.odometer)
        return FaultReport(
            date: date, variant: variant, variantName: definition.variant(variant)?.name ?? variant.rawValue,
            isDemo: isDemo, odometer: odometer, entries: entries
        )
    }

    /// Reads the faults of one computer, after finding out which version it is.
    public func read(_ ecu: EcuDefinition) async throws -> EcuScanResult {
        switch try await findLayout(of: ecu) {
        case .answered(let layoutId): try await read(ecu, layout: layoutId)
        case .unclear: try await read(ecu, layout: nil)
        case .noAnswer: .noAnswer
        }
    }

    /// What the computer remembers about a fault. What it refuses to tell, or tells in another
    /// form, is left out.
    public func details(_ fault: Fault) async throws -> [FaultDetailKind: Int] {
        guard let ecu = definition.ecu(fault.ecuId), let failureType = fault.failureType,
              let faults = ecu.faults(layout: fault.layoutId) else { return [:] }
        let code = [UInt8(fault.code >> 8), UInt8(fault.code & 0xFF), failureType]
        var details: [FaultDetailKind: Int] = [:]
        for detail in faults.details {
            guard case .positive(let data) = try await ask(ecu, [0x19, 0x06] + code + [detail.record]),
                  data.count >= 5 + detail.length, data.starts(with: code), data[4] == detail.record else { continue }
            details[detail.kind] = data[5..<5 + detail.length].reduce(0) { $0 << 8 | Int($1) }
        }
        return details
    }

    func read(_ ecu: EcuDefinition, layout layoutId: String?) async throws -> EcuScanResult {
        guard let faults = ecu.faults(layout: layoutId) else { return .noAnswer }
        let result = try await read(ecu, layout: layoutId, query: faults.query)
        guard let fallback = faults.fallback else { return result }
        switch result {
        case .noAnswer, .refused:
            // The first refusal says more than a silence.
            let second = try await read(ecu, layout: layoutId, query: fallback)
            return second == .noAnswer ? result : second
        case .faults, .none, .unreadable: return result
        }
    }

    enum LayoutLookup {
        /// The id is nil when the computer has a single version, or one that is not known.
        case answered(layoutId: String?)
        /// It answered, but its version could not be told this time.
        case unclear
        case noAnswer
    }

    func findLayout(of ecu: EcuDefinition) async throws -> LayoutLookup {
        do {
            return .answered(layoutId: try await LayoutDetector.detect(ecu) { try await session.request(ecu, $0) })
        } catch is LayoutDetector.Inconclusive {
            return .unclear
        } catch let error as SessionError where error.leavesAdapterUsable {
            return error.isBrokenAnswer ? .unclear : .noAnswer
        }
    }

    private func read(
        _ ecu: EcuDefinition, layout layoutId: String?, query: FaultsDefinition.Query
    ) async throws -> EcuScanResult {
        switch try await ask(ecu, query.send) {
        case nil, .pending: return .noAnswer
        case .mismatch: return .unreadable
        case .negative(let code): return .refused(code)
        case .positive(let data):
            let parser = FaultParser(ecuId: ecu.id, layoutId: layoutId, catalog: definition.faultCatalog)
            guard let faults = parser.parse(data, format: query.format) else { return .unreadable }
            return faults.isEmpty ? .none : .faults(faults)
        }
    }

    /// Nil when the computer does not answer. An answer that came damaged is a mismatch.
    private func ask(_ ecu: EcuDefinition, _ bytes: [UInt8]) async throws -> DiagnosticReply? {
        do {
            return try await session.request(ecu, bytes)
        } catch let error as SessionError where error.leavesAdapterUsable {
            return error.isBrokenAnswer ? .mismatch : nil
        }
    }
}
