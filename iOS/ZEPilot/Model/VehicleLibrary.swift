import Foundation
import ZEPilotCore

/// What the app knows about the van and the adapters, read once from the two files of `Protocol/data`.
struct VehicleLibrary {
    let definition: VehicleDefinition
    let adapters: AdapterCatalog
    /// Who published what the app knows about adapters.
    let adapterSources: [AdapterSource]
    /// Every value once, in the order of the definition, then those the app calculates.
    let signals: [SignalInfo]
    private let index: [String: SignalInfo]

    init(definition: VehicleDefinition, adapters: AdapterCatalog, adapterSources: [AdapterSource]) {
        self.definition = definition
        self.adapters = adapters
        self.adapterSources = adapterSources
        var order: [String] = []
        var origins: [String: [VehicleDefinition.SignalOrigin]] = [:]
        for origin in definition.signalOrigins {
            if origins[origin.signal.id] == nil { order.append(origin.signal.id) }
            origins[origin.signal.id, default: []].append(origin)
        }
        signals = order.compactMap { SignalInfo(origins: origins[$0] ?? []) } + DerivedSignal.allCases.map(SignalInfo.init)
        var index: [String: SignalInfo] = [:]
        for signal in signals {
            index[signal.id] = signal
            for number in signal.elementNumbers { index[signal.readingId(number)] = signal }
        }
        self.index = index
    }

    static func load(from bundle: Bundle = .main) throws -> VehicleLibrary {
        func data(_ name: String) throws -> Data {
            guard let url = bundle.url(forResource: name, withExtension: "json") else { throw CocoaError(.fileNoSuchFile) }
            return try Data(contentsOf: url)
        }
        let adapters = try data("adapters")
        return VehicleLibrary(
            definition: try VehicleDefinition.decode(try data("kangoo-ze")),
            adapters: try AdapterCatalog.decode(adapters),
            adapterSources: try JSONDecoder().decode(AdapterSource.File.self, from: adapters).sources
        )
    }

    /// The description of a value. `readingId` is the id of a signal or of an element such as `cell.12`.
    func signal(_ readingId: String) -> SignalInfo? { index[readingId] }

    func signals(in category: SignalCategory) -> [SignalInfo] {
        signals.filter { $0.category == category }
    }
}

struct AdapterSource: Decodable, Identifiable {
    struct File: Decodable {
        let sources: [AdapterSource]
    }

    let id: String
    let title: String
    let url: String
}

/// How to show one value, whatever computer or calculation it comes from.
struct SignalInfo: Identifiable {
    let id: String
    let name: LocalizedText
    let category: SignalCategory
    let unit: String?
    let decimals: Int
    let kind: SignalKind
    /// The places the van gives it from: one for each version of a computer. Empty when calculated.
    let origins: [VehicleDefinition.SignalOrigin]
    let derived: DerivedSignal?
    /// The numbers of the elements of an array, such as the 96 cells.
    let elementNumbers: [Int]

    init?(origins: [VehicleDefinition.SignalOrigin]) {
        guard let signal = origins.first?.signal else { return nil }
        id = signal.id
        name = signal.name
        category = signal.category
        unit = signal.unit
        decimals = origins.map(\.signal.decimals).max() ?? signal.decimals
        kind = signal.kind
        self.origins = origins
        derived = nil
        elementNumbers = Set(origins.compactMap(\.signal.array).flatMap { $0.firstIndex..<$0.firstIndex + $0.count }).sorted()
    }

    init(_ derived: DerivedSignal) {
        id = derived.id
        name = derived.name
        category = .battery
        unit = derived.unit
        decimals = derived.decimals
        kind = .number
        origins = []
        self.derived = derived
        elementNumbers = []
    }

    var isArray: Bool { !elementNumbers.isEmpty }

    func readingId(_ element: Int) -> String { "\(id).\(element)" }

    /// The ids of its readings: its own, or one for each element.
    var readingIds: [String] { isArray ? elementNumbers.map(readingId) : [id] }

    /// False for a value that only another version of a computer gives.
    func isOffered(for layouts: [String: DetectedLayout]) -> Bool {
        derived != nil || !origins(for: layouts).isEmpty
    }

    /// `Cell 12`, `Sensor 3`, or the name of the signal with the number.
    func elementName(_ number: Int) -> String {
        switch id {
        case SignalID.cell: String(localized: "Cell \(number)")
        case SignalID.module: String(localized: "Sensor \(number)")
        default: "\(name.local) \(number)"
        }
    }

    func name(of readingId: String) -> String {
        elementNumber(of: readingId).map(elementName) ?? name.local
    }

    /// The number of the element `readingId` stands for, if any.
    func elementNumber(of readingId: String) -> Int? {
        readingId == id ? nil : readingId.split(separator: ".").last.flatMap { Int($0) }
    }

    func stateName(_ value: Double) -> String? {
        origins.lazy.compactMap { $0.signal.stateName(value) }.first?.local
    }

    /// The origins that exist on this van, as far as the versions of its computers are known.
    func origins(for layouts: [String: DetectedLayout]) -> [VehicleDefinition.SignalOrigin] {
        origins.filter { origin in
            guard let layoutId = origin.layoutId, let ecuId = origin.ecuId, let detected = layouts[ecuId] else { return true }
            return detected == .known(layoutId)
        }
    }

    /// How well the value is known on a version of the van.
    func evidence(for variant: VehicleVariant, layouts: [String: DetectedLayout]) -> Reliability {
        if derived != nil { return .calculated }
        let levels = origins(for: layouts).compactMap { $0.signal.evidence(for: variant) }
        return EvidenceLevel.allCases.first(where: levels.contains).map(Reliability.known) ?? .unknown
    }
}

/// The version of a computer, once it told it.
enum DetectedLayout: Hashable {
    case known(String)
    /// It answered like no version of the definition: its own values are not read.
    case unrecognized
}

enum Reliability: Hashable {
    case known(EvidenceLevel)
    case calculated
    case unknown
}

/// The values the screens name themselves. What they mean stays in the definition.
enum SignalID {
    static let soc = "battery.soc"
    static let soh = "battery.soh"
    static let voltage = "battery.voltage"
    static let current = "battery.current"
    static let energy = "battery.energy"
    static let batteryTemperature = "battery.temperature"
    static let warmestPoint = "battery.temperatureMax"
    static let insulation = "battery.insulation"
    static let contactors = "battery.contactors"
    static let consumedTotal = "battery.consumedTotal"
    static let speed = "vehicle.speed"
    static let range = "vehicle.range"
    static let odometer = "vehicle.odometer"
    static let motorControllerOdometer = "evc.odometer"
    static let vin = "vehicle.vin"
    static let meanConsumption = "trip.meanConsumption"
    static let statorTemperature = "motor.statorTemperature"
    static let inverterTemperature = "motor.inverterTemperature"
    static let outside = "climate.outside"
    static let lowVoltage = "lowVoltage.battery"
    static let chargeMode = "charge.mode"
    static let plug = "charge.plug"
    static let chargeStatus = "charge.status"
    static let mainsPower = "charge.mainsPower"
    static let timeLeft = "charge.timeLeft"
    static let pilotCurrent = "charge.pilotCurrent"
    static let cell = "cell"
    static let module = "module"
    static let power = DerivedSignal.power.id

    enum ChargeLog {
        static let odometer = "chargeLog.odometer"
        static let end = "chargeLog.end"
        static let type = "chargeLog.type"
        static let soc = "chargeLog.soc"
        static let temperature = "chargeLog.temperature"
        static let duration = "chargeLog.duration"
        static let all: Set<String> = [odometer, end, type, soc, temperature, duration]
    }
}
