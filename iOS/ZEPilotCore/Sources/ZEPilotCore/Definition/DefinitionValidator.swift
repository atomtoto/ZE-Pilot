/// The checks a definition must pass before the app uses it. Each message names the entry at fault.
struct DefinitionValidator {
    let definition: VehicleDefinition
    let file: DefinitionFile

    func validate() throws(DefinitionError) {
        try validatePolicy()
        try validateReferences()
        for ecu in definition.ecus { try validate(ecu) }
        for request in definition.requests { try validate(request) }
        for frame in definition.broadcasts {
            try require(frame.period > 0, "\(frame.id): the period must be positive")
            for signal in frame.signals { try validate(signal, in: frame.id, length: frame.minimumLength) }
        }
        try validateIdentification()
        try validateClearChecks()
        try validateTwins()
    }

    /// A service that could write must not go unnoticed, even if the policy would ignore it.
    private func validatePolicy() throws(DefinitionError) {
        for text in file.policy.readServices {
            let isRead = Hex.bytes(text)?.first.map(RequestPolicy.readOnlyServices.contains) ?? false
            try require(isRead, "policy: \(text) is not a read service")
        }
    }

    private func validateReferences() throws(DefinitionError) {
        try requireUnique(definition.sources.map(\.id), "source")
        try requireUnique(definition.ecus.map(\.id), "ecu")
        try requireUnique(definition.ecus.flatMap(\.layouts).map(\.id), "layout")
        try requireUnique(definition.requests.map(\.id) + definition.broadcasts.map(\.id), "request")
        for variant in VehicleVariant.allCases {
            guard let found = definition.variant(variant) else { throw DefinitionError("variant \(variant.rawValue) is missing") }
            try require(found.cells > 0 && found.usableEnergy > 0, "\(variant.rawValue): cells and energy must be positive")
            try requireSources(found.sources, in: variant.rawValue)
        }
        try requireSources(file.identification.sources, in: "identification")
        try requireSources(file.clearFaults.sources, in: "clearFaults")
        try requireSources(file.faultNames.sources, in: "faultNames")
        for entry in file.faultNames.entries {
            let place = "faultNames \(Fault.codeText(entry.codes.lowerBound, failureType: nil))"
            try requireLayout(entry.layoutId, ecu: entry.ecuId, in: place)
        }
    }

    private func validate(_ ecu: EcuDefinition) throws(DefinitionError) {
        try require(ecu.tx <= 0x1FFF_FFFF && ecu.rx <= 0x1FFF_FFFF && ecu.tx != ecu.rx, "\(ecu.id): wrong CAN ids")
        if let faults = ecu.faults { try validate(faults, in: ecu.id) }
        for layout in ecu.layouts {
            try require(!layout.probes.isEmpty, "\(layout.id): no probe")
            for probe in layout.probes {
                try requireReadable(probe.send, in: "\(layout.id) probe")
                try require(probe.minimumLength <= probe.maximumLength ?? .max, "\(layout.id): wrong probe lengths")
                try require(probe.offset >= 0 && probe.offset + probe.ascii.count <= probe.minimumLength,
                            "\(layout.id): the probe reads past its minimum length")
            }
            if let faults = layout.faults { try validate(faults, in: layout.id) }
        }
    }

    private func validate(_ faults: FaultsDefinition, in place: String) throws(DefinitionError) {
        try requireReadable(faults.query.send, in: "\(place) faults")
        if let fallback = faults.fallback { try requireReadable(fallback.send, in: "\(place) faults") }
        if let clear = faults.clear {
            try require(clear == RequestPolicy.clearAllFaults, "\(place): clear must be \(Hex.string(RequestPolicy.clearAllFaults))")
        }
        for detail in faults.details {
            try require((1...4).contains(detail.length), "\(place): wrong length of record \(Hex.string([detail.record]))")
        }
    }

    private func validate(_ request: RequestDefinition) throws(DefinitionError) {
        try requireLayout(request.layoutId, ecu: request.ecuId, in: request.id)
        try requireReadable(request.send, in: request.id)
        try require(request.period > 0, "\(request.id): the period must be positive")
        try require(request.minimumLength <= request.maximumLength ?? .max, "\(request.id): maximumLength is below minimumLength")
        for signal in request.signals { try validate(signal, in: request.id, length: request.minimumLength) }
    }

    private func validate(_ signal: SignalDefinition, in owner: String, length: Int) throws(DefinitionError) {
        let place = "\(owner) \(signal.id)"
        try requireSources(signal.sources, in: place)
        try require(signal.kind == .text ? signal.length > 0 : (1...4).contains(signal.length), "\(place): wrong length")
        try require(signal.bitOffset >= 0 && signal.bitLength > 0 && signal.bitOffset + signal.bitLength <= signal.length * 8,
                    "\(place): bits outside the signal")
        if let array = signal.array {
            try require(array.count > 0 && array.stride > 0, "\(place): wrong count or stride")
        }
        try require(signal.offset >= 0 && signal.endOffset <= length, "\(place): bytes past the minimum length")
        try require(signal.scale != 0 && signal.scale.isFinite && signal.add.isFinite, "\(place): wrong scale")
        try require(signal.minimum ?? -.infinity <= signal.maximum ?? .infinity, "\(place): min is above max")
        try require((signal.kind == .state) == !signal.states.isEmpty, "\(place): states do not match the kind")
    }

    private func validateIdentification() throws(DefinitionError) {
        let identification = definition.identification
        try requireReadable(identification.send, in: "identification")
        for field in identification.fields {
            try require(field.offset >= 0 && field.length > 0 && field.offset + field.length <= identification.minimumLength,
                        "identification \(field.id): bytes past the minimum length")
        }
    }

    /// The checks before clearing are read on the spot, so each needs a request that always applies.
    private func validateClearChecks() throws(DefinitionError) {
        for check in definition.clearChecks {
            try require(!check.accepted.isEmpty, "clearFaults \(check.signalId): no accepted value")
            let isReadable = definition.origins(of: check.signalId).contains { $0.ecuId != nil && $0.layoutId == nil }
            try require(isReadable, "clearFaults: \(check.signalId) cannot be asked")
        }
        let includesSpeed = definition.clearChecks.contains { $0.signalId == KnownSignal.speed }
        try require(includesSpeed, "clearFaults: \(KnownSignal.speed) must be checked")
    }

    /// Two values may stand for each other only if they measure the same thing.
    private func validateTwins() throws(DefinitionError) {
        try requireUnique(definition.twins.flatMap(\.signals), "twin")
        for twin in definition.twins {
            let place = "twins \(twin.signals.joined(separator: ", "))"
            try require(twin.signals.count == 2 && twin.tolerance >= 0, "\(place): two values and a tolerance are needed")
            let origins = twin.signals.map(definition.origins(of:))
            // Each one is named after its computer when they differ.
            try require(origins.allSatisfy { $0.contains { $0.ecuId != nil } }, "\(place): each must be asked to a computer")
            try require(Set(origins.flatMap { $0.map(\.signal.unit) }).count == 1, "\(place): the units differ")
        }
    }

    // MARK: Requirements

    private func require(_ condition: Bool, _ message: @autoclosure () -> String) throws(DefinitionError) {
        guard condition else { throw DefinitionError(message()) }
    }

    private func requireUnique(_ ids: [String], _ kind: String) throws(DefinitionError) {
        var seen: Set<String> = []
        for id in ids {
            try require(seen.insert(id).inserted, "\(kind) \(id) appears twice")
        }
    }

    private func requireSources(_ ids: [String], in place: String) throws(DefinitionError) {
        try require(!ids.isEmpty, "\(place): no source")
        for id in ids {
            try require(definition.source(id) != nil, "\(place): unknown source \(id)")
        }
    }

    private func requireLayout(_ layoutId: String?, ecu ecuId: String, in place: String) throws(DefinitionError) {
        guard let ecu = definition.ecu(ecuId) else { throw DefinitionError("\(place): unknown ecu \(ecuId)") }
        if let layoutId {
            try require(ecu.layouts.contains { $0.id == layoutId }, "\(place): unknown layout \(layoutId)")
        }
    }

    private func requireReadable(_ send: [UInt8], in place: String) throws(DefinitionError) {
        do {
            try definition.policy.validateRead(send)
        } catch {
            throw DefinitionError("\(place): \(Hex.string(send)) is not a read request")
        }
    }
}
