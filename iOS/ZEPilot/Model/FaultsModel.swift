import Foundation
import ZEPilotCore

/// The last fault scan, and the one under way.
@Observable final class FaultsModel {
    struct EcuResult: Identifiable, Hashable {
        let ecu: EcuDefinition
        let result: EcuScanResult

        var id: String { ecu.id }

        var faults: [Fault] {
            if case .faults(let faults) = result { faults } else { [] }
        }

        /// The engine knows how to clear this version of the computer.
        var isClearable: Bool { ecu.faults(layout: faults.first?.layoutId)?.clear != nil }
    }

    private(set) var isScanning = false
    /// The computer being read. Nil until the scan has the adapter for itself.
    private(set) var progress: ScanProgress?
    private(set) var report: FaultReport?
    /// What each computer holds now: like the report, but up to date after a clearing.
    private(set) var results: [EcuResult] = []
    /// Why the last scan could not be done.
    private(set) var problem: LocalizedStringResource?

    @ObservationIgnored private let definition: VehicleDefinition
    @ObservationIgnored private let connection: VehicleConnection
    @ObservationIgnored private var scan: Task<Void, Never>?

    init(definition: VehicleDefinition, connection: VehicleConnection) {
        self.definition = definition
        self.connection = connection
    }

    var faultCount: Int { results.reduce(0) { $0 + $1.faults.count } }

    func startScan(variant: VehicleVariant) {
        guard scan == nil else { return }
        problem = nil
        isScanning = true
        scan = Task {
            await run(variant: variant)
            isScanning = false
            progress = nil
            scan = nil
        }
    }

    func cancelScan() { scan?.cancel() }

    /// Another van, or another connection: its faults are not these.
    func reset() {
        cancelScan()
        report = nil
        results = []
        problem = nil
    }

    /// Replaces what a computer holds, after a clearing.
    func update(_ ecuId: String, to result: EcuScanResult) {
        results = results.map { $0.id == ecuId ? EcuResult(ecu: $0.ecu, result: result) : $0 }
    }

    /// What the computer remembers about a fault, asked now.
    func details(of fault: Fault) async throws -> [FaultDetailKind: Int] {
        try await connection.exclusive { [definition, clock = connection.clock] session in
            try await FaultReader(session: session, definition: definition, clock: clock).details(fault)
        }
    }

    private func run(variant: VehicleVariant) async {
        let (steps, reporter) = AsyncStream.makeStream(of: ScanProgress.self)
        let follower = Task { for await step in steps { progress = step } }
        do {
            let report = try await connection.exclusive { [definition, clock = connection.clock, isDemo = connection.isDemo] session in
                try await FaultReader(session: session, definition: definition, clock: clock)
                    .scan(variant: variant, isDemo: isDemo) { reporter.yield($0) }
            }
            // It may be stopped, or forgotten, just as it ends.
            try Task.checkCancellation()
            self.report = report
            results = report.entries.map { EcuResult(ecu: $0.ecu, result: $0.result) }
        } catch {
            // When the owner stopped it there is nothing to say. In any case the previous result stays.
            if !Task.isCancelled { problem = error.exchangeMessage }
        }
        reporter.finish()
        await follower.value
    }
}
