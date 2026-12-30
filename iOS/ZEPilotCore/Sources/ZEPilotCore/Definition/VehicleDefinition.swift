import Foundation

/// Everything the app knows about the van, read from `Protocol/data/kangoo-ze.json`.
public struct VehicleDefinition: Sendable {
    public let name: String
    public let platform: String
    public let variants: [VariantDefinition]
    public let sources: [SourceReference]
    public let ecus: [EcuDefinition]
    public let requests: [RequestDefinition]
    public let broadcasts: [BroadcastDefinition]
    public let identification: IdentificationDefinition
    public let clearChecks: [ClearCheckDefinition]
    public let twins: [TwinDefinition]
    public let faultCatalog: FaultCatalog
    public let policy: RequestPolicy

    /// Reads and checks a definition. Throws `DefinitionError` rather than accept one that could
    /// decode wrong values or send something unexpected.
    public static func decode(_ data: Data) throws(DefinitionError) -> VehicleDefinition {
        let version = try DefinitionError.decoding(DefinitionFile.Version.self, from: data)
        guard version.schema == 1 else { throw DefinitionError("schema \(version.schema) is not supported") }
        let file = try DefinitionError.decoding(DefinitionFile.self, from: data)
        let definition = try VehicleDefinition(file)
        try DefinitionValidator(definition: definition, file: file).validate()
        return definition
    }

    private init(_ file: DefinitionFile) throws(DefinitionError) {
        name = file.vehicle.name
        platform = file.vehicle.platform
        variants = file.variants
        sources = file.sources
        ecus = file.ecus
        requests = file.requests
        broadcasts = file.broadcasts
        identification = file.identification
        clearChecks = file.clearFaults.checks
        twins = file.twins
        var failureTypes: [UInt8: LocalizedText] = [:]
        for (text, name) in file.failureTypes {
            failureTypes[try Self.byte(text, in: "failureTypes")] = name
        }
        faultCatalog = FaultCatalog(entries: file.faultNames.entries, failureTypes: failureTypes)
        var services: Set<UInt8> = []
        for text in file.policy.readServices {
            services.insert(try Self.byte(text, in: "policy.readServices"))
        }
        policy = RequestPolicy(readServices: services, ecus: file.ecus)
    }

    private static func byte(_ text: String, in place: String) throws(DefinitionError) -> UInt8 {
        guard let bytes = Hex.bytes(text), bytes.count == 1 else {
            throw DefinitionError("\(place): \"\(text)\" is not a hex byte")
        }
        return bytes[0]
    }
}

extension VehicleDefinition {
    /// One place a value can come from.
    public struct SignalOrigin: Hashable, Sendable {
        public enum Source: Hashable, Sendable {
            case request(RequestDefinition)
            case broadcast(BroadcastDefinition)
        }

        public let signal: SignalDefinition
        public let source: Source

        /// Nil for a frame the van sends by itself.
        public var ecuId: String? {
            if case .request(let request) = source { request.ecuId } else { nil }
        }

        /// Set when only this version of the computer gives the value.
        public var layoutId: String? {
            if case .request(let request) = source { request.layoutId } else { nil }
        }
    }

    public func ecu(_ id: String) -> EcuDefinition? {
        ecus.first { $0.id == id }
    }

    public func variant(_ id: VehicleVariant) -> VariantDefinition? {
        variants.first { $0.id == id }
    }

    public func source(_ id: String) -> SourceReference? {
        sources.first { $0.id == id }
    }

    /// Every value of the definition, in its order. A value several layouts give comes once for each.
    public var signalOrigins: [SignalOrigin] {
        requests.flatMap { request in request.signals.map { SignalOrigin(signal: $0, source: .request(request)) } }
            + broadcasts.flatMap { frame in frame.signals.map { SignalOrigin(signal: $0, source: .broadcast(frame)) } }
    }

    /// Where a reading comes from. `readingId` is a signal id, or an element such as `cell.12`.
    public func origins(of readingId: String) -> [SignalOrigin] {
        signalOrigins.filter { $0.signal.id == readingId || $0.signal.readingIds.contains(readingId) }
    }

    /// Requests whose answers identify the owner's van, to keep them out of a shared log.
    var identityRequests: [[UInt8]] {
        requests.filter { $0.signals.contains { $0.category == .identity } }.map(\.send)
    }
}

/// The file as it is written.
struct DefinitionFile: Decodable {
    struct Version: Decodable {
        let schema: Int
    }

    struct Vehicle: Decodable {
        let name: String
        let platform: String
    }

    struct Policy: Decodable {
        let readServices: [String]
    }

    struct ClearFaults: Decodable {
        let checks: [ClearCheckDefinition]
        let sources: [String]
    }

    struct FaultNames: Decodable {
        let sources: [String]
        let entries: [FaultCatalog.Entry]
    }

    let vehicle: Vehicle
    let variants: [VariantDefinition]
    let sources: [SourceReference]
    let policy: Policy
    let ecus: [EcuDefinition]
    let requests: [RequestDefinition]
    let broadcasts: [BroadcastDefinition]
    let identification: IdentificationDefinition
    let clearFaults: ClearFaults
    let twins: [TwinDefinition]
    let faultNames: FaultNames
    let failureTypes: [String: LocalizedText]
}
