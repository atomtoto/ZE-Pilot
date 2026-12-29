/// How well a value is known on one version of the van.
public enum EvidenceLevel: String, Codable, CaseIterable, Sendable {
    /// Compared with a reference (dashboard, second measurement) on that van.
    case confirmed
    /// That van, or its battery pack on a bench, answered with a plausible value.
    case seen
    /// Known from the computer's published layout only.
    case published
}

/// The two versions of the van. The one the owner chose only decides which evidence is shown:
/// the replies alone decide how bytes are decoded.
public enum VehicleVariant: String, Codable, CaseIterable, Sendable {
    case ze33, ze22
}

public struct VariantDefinition: Hashable, Identifiable, Decodable, Sendable {
    public let id: VehicleVariant
    public let name: String
    public let years: String
    /// kWh.
    public let usableEnergy: Double
    /// Number of cells in series, each with its own voltage.
    public let cells: Int
    public let sources: [String]
}

/// Where the values come from, to credit it in the app.
public struct SourceReference: Hashable, Identifiable, Decodable, Sendable {
    public let id: String
    public let title: String
    public let url: String
    public let revision: String
    /// What was taken from it.
    public let use: String
}
