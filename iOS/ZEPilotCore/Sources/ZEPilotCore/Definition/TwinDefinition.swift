/// The same quantity, as two computers report it.
public struct TwinDefinition: Decodable, Hashable, Sendable {
    /// The one shown when both agree, then the other.
    public let signals: [String]
    /// The largest difference that is only rounding, in the unit of the values.
    public let tolerance: Double
}

/// The lines a list of values needs.
public struct DistinctValues: Equatable, Sendable {
    public let ids: [String]
    /// Those of twins that disagree: only the computer tells them apart.
    public let differing: Set<String>
}

extension VehicleDefinition {
    /// `ids`, in their order, without the twins that would only repeat a line. Of two twins, the
    /// one that has a value stays, and the first when both agree or neither has one.
    public func distinctValues(_ ids: [String], value: (String) -> Double?) -> DistinctValues {
        var hidden: Set<String> = []
        var differing: Set<String> = []
        for twin in twins where twin.signals.allSatisfy(ids.contains) {
            let first = twin.signals[0], second = twin.signals[1]
            switch (value(first), value(second)) {
            case let (one?, other?) where abs(one - other) > twin.tolerance: differing.formUnion(twin.signals)
            case (nil, .some): hidden.insert(first)
            default: hidden.insert(second)
            }
        }
        return DistinctValues(ids: ids.filter { !hidden.contains($0) }, differing: differing)
    }
}
