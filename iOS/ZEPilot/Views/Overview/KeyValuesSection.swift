import SwiftUI
import ZEPilotCore

/// The values an owner looks at most, as tiles. Each leads to its details.
struct KeyValuesSection: View {
    let open: (String) -> Void

    static let ids = [
        SignalID.speed, SignalID.energy, SignalID.soh, SignalID.batteryTemperature, SignalID.lowVoltage,
        SignalID.odometer, SignalID.motorControllerOdometer, SignalID.statorTemperature, SignalID.inverterTemperature,
        SignalID.outside, SignalID.meanConsumption,
    ]
    /// With fewer tiles than this, the section would look broken: the missing ones stay, with a dash.
    private static let fewest = 4

    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let columns = typeSize.isAccessibilitySize
            ? [GridItem(.flexible())] : [GridItem(.adaptive(minimum: 150), spacing: 12)]
        Section("Key values") {
            LazyVGrid(columns: columns, spacing: 12) {
                ForEach(shownIds, id: \.self) { id in
                    if let signal = model.library.signal(id) {
                        Button { open(id) } label: {
                            ValueTile(store: model.connection.values[id], signal: signal)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .listRowInsets(EdgeInsets())
            .listRowBackground(Color.clear)
        }
    }

    private var shownIds: [String] {
        let connection = model.connection
        // The dashboard's counter, or the motor controller's when the dashboard does not answer.
        let hasDashboard = connection.values[SignalID.odometer].hasAnswered || !connection.values[SignalID.motorControllerOdometer].hasAnswered
        let unused = hasDashboard ? SignalID.motorControllerOdometer : SignalID.odometer
        let candidates = Self.ids.filter { id in
            id != unused && (id != SignalID.speed || connection.activity == .driving)
        }
        guard connection.isVanKnown else { return candidates }
        let answered = candidates.filter { connection.values[$0].hasAnswered }
        return answered.count >= Self.fewest ? answered : candidates
    }
}

private struct ValueTile: View {
    let store: ValueStore
    let signal: SignalInfo

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Label {
                Text(signal.name.local)
            } icon: {
                Image(systemName: Self.symbol(signal.id)).foregroundStyle(.tint)
            }
            .labelStyle(.compact)
            .font(.subheadline)
            .foregroundStyle(.secondary)
            Spacer(minLength: 0)
            VStack(alignment: .leading) {
                ValueText(store: store, signal: signal, showsReason: false)
                    .font(.system(.title2, design: .rounded).weight(.semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                if !store.isCurrent { Text(store.absence.message).font(.caption).foregroundStyle(.secondary) }
            }
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 20))
        .contentShape(.rect(cornerRadius: 20))
        .accessibilityElement(children: .combine)
    }

    private static func symbol(_ id: String) -> String {
        switch id {
        case SignalID.speed: "gauge.with.needle"
        case SignalID.energy: "bolt.batteryblock"
        case SignalID.soh: "heart"
        case SignalID.batteryTemperature: "thermometer.medium"
        case SignalID.lowVoltage: "minus.plus.batteryblock"
        case SignalID.odometer, SignalID.motorControllerOdometer: "road.lanes"
        case SignalID.statorTemperature: "engine.combustion"
        case SignalID.inverterTemperature: "waveform.path"
        case SignalID.outside: "cloud.sun"
        default: "leaf"
        }
    }
}
