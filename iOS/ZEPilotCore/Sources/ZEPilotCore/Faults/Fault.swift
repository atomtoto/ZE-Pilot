import Foundation

/// One fault code a computer remembers.
public struct Fault: Hashable, Identifiable, Sendable {
    public let ecuId: String
    public let layoutId: String?
    public let code: UInt16
    /// What kind of failure, for computers that say it.
    public let failureType: UInt8?
    /// The status byte as received. Its bits depend on the format.
    public let status: UInt8
    /// Present now.
    public let isActive: Bool
    /// Kept in memory, present or not.
    public let isStored: Bool
    /// Nil when this computer's name for the code is not published.
    public let title: LocalizedText?
    public let failure: LocalizedText?
    /// Concerns the high-voltage system, which only a trained person may touch.
    public let highVoltage: Bool

    public var id: String { "\(ecuId) \(codeText)" }

    /// `P0A0D-13`, or `P0A0D` without a failure type.
    public var codeText: String { Self.codeText(code, failureType: failureType) }

    /// The top two bits give the letter: powertrain, chassis, body or network.
    static func codeText(_ code: UInt16, failureType: UInt8?) -> String {
        let letter = ["P", "C", "B", "U"][Int(code >> 14)]
        let digits = Hex.string([UInt8(code >> 8) & 0x3F, UInt8(code & 0xFF)])
        return letter + digits + (failureType.map { "-" + Hex.string([$0]) } ?? "")
    }
}

/// The bits of the ISO 14229 fault status, which computers answering in the UDS form use.
public enum FaultStatusBit: UInt8, CaseIterable, Sendable {
    case testFailed = 0x01
    case testFailedThisCycle = 0x02
    case pending = 0x04
    case confirmed = 0x08
    case notCompletedSinceClear = 0x10
    case failedSinceClear = 0x20
    case notCompletedThisCycle = 0x40
    case warningIndicator = 0x80

    public func isSet(in status: UInt8) -> Bool { status & rawValue != 0 }
}

/// Reads the list of faults in an answer.
struct FaultParser {
    let ecuId: String
    let layoutId: String?
    let catalog: FaultCatalog

    /// Nil when the answer does not have the expected form: a wrong list would be worse than none.
    /// - Parameter data: the bytes after the echo, `59 02` or `57`.
    func parse(_ data: [UInt8], format: FaultFormat) -> [Fault]? {
        switch format {
        case .uds: parseUds(data)
        case .kwp: parseKwp(data)
        }
    }

    /// The mask of the statuses the computer knows, then code, failure type and status of each fault.
    private func parseUds(_ data: [UInt8]) -> [Fault]? {
        guard !data.isEmpty, (data.count - 1).isMultiple(of: 4) else { return nil }
        return records(data.dropFirst(), length: 4).map { record in
            fault(
                code: record[0], record[1], failureType: record[2], status: record[3],
                active: FaultStatusBit.testFailed.rawValue, stored: FaultStatusBit.confirmed.rawValue
            )
        }
    }

    /// The number of faults, then code and status of each.
    private func parseKwp(_ data: [UInt8]) -> [Fault]? {
        guard let count = data.first, data.count == 1 + Int(count) * 3 else { return nil }
        return records(data.dropFirst(), length: 3).map { record in
            fault(code: record[0], record[1], failureType: nil, status: record[2], active: 0x20, stored: 0x40)
        }
    }

    /// Cuts the list into records, without the empty ones some computers fill it with.
    private func records(_ data: ArraySlice<UInt8>, length: Int) -> [[UInt8]] {
        stride(from: data.startIndex, to: data.endIndex, by: length)
            .map { Array(data[$0..<$0 + length]) }
            .filter { $0[0] != 0 || $0[1] != 0 }
    }

    private func fault(
        code high: UInt8, _ low: UInt8, failureType: UInt8?, status: UInt8, active: UInt8, stored: UInt8
    ) -> Fault {
        let code = UInt16(high) << 8 | UInt16(low)
        let name = catalog.name(ecu: ecuId, layout: layoutId, code: code)
        return Fault(
            ecuId: ecuId, layoutId: layoutId, code: code, failureType: failureType, status: status,
            isActive: status & active != 0, isStored: status & stored != 0,
            title: name?.title, failure: failureType.flatMap(catalog.failure), highVoltage: name?.highVoltage ?? false
        )
    }
}
