import Foundation

public enum RequestPolicyError: Error, Hashable, Sendable {
    case empty
    /// More than one CAN frame can carry.
    case tooLong
    /// The service writes to the van, opens a session or is unknown.
    case notReadOnly(service: UInt8)
    /// Not the exact request the definition gives to clear the faults of this computer.
    case clearNotAllowed(ecuId: String)
}

/// A request the policy accepted. The session takes nothing else, and only `RequestPolicy` can
/// make one: no byte can reach the van without having been checked.
struct VehicleRequest: Hashable, Sendable {
    let bytes: [UInt8]

    fileprivate init(bytes: [UInt8]) {
        self.bytes = bytes
    }
}

/// The rules that keep the app from changing anything in the van.
public struct RequestPolicy: Hashable, Sendable {
    /// Services that only read, in ISO 15031, ISO 14229 and ISO 14230. The definition can allow
    /// fewer, never more.
    static let readOnlyServices: Set<UInt8> = [0x01, 0x02, 0x03, 0x07, 0x09, 0x0A, 0x17, 0x19, 0x1A, 0x21, 0x22]
    /// The only write the app knows: clear all the fault codes of one computer.
    static let clearAllFaults: [UInt8] = [0x14, 0xFF, 0xFF, 0xFF]

    let readServices: Set<UInt8>
    /// Computers whose fault codes may be cleared.
    let clearableEcus: Set<String>

    init(readServices: Set<UInt8>, ecus: [EcuDefinition]) {
        self.readServices = readServices.intersection(Self.readOnlyServices)
        clearableEcus = Set(ecus.filter { ecu in
            ([ecu.faults] + ecu.layouts.map(\.faults)).contains { $0?.clear == Self.clearAllFaults }
        }.map(\.id))
    }

    /// Throws `RequestPolicyError` unless the request only reads.
    public func validateRead(_ bytes: [UInt8]) throws(RequestPolicyError) {
        _ = try readRequest(bytes)
    }

    /// Throws `RequestPolicyError` unless these are the exact bytes that clear this computer's faults.
    public func validateClear(_ bytes: [UInt8], ecu ecuId: String) throws(RequestPolicyError) {
        _ = try clearRequest(bytes, ecu: ecuId)
    }

    func readRequest(_ bytes: [UInt8]) throws(RequestPolicyError) -> VehicleRequest {
        guard let service = bytes.first else { throw .empty }
        guard readServices.contains(service) else { throw .notReadOnly(service: service) }
        guard bytes.count <= 7 else { throw .tooLong }
        return VehicleRequest(bytes: bytes)
    }

    func clearRequest(_ bytes: [UInt8], ecu ecuId: String) throws(RequestPolicyError) -> VehicleRequest {
        guard bytes == Self.clearAllFaults, clearableEcus.contains(ecuId) else { throw .clearNotAllowed(ecuId: ecuId) }
        return VehicleRequest(bytes: bytes)
    }
}
