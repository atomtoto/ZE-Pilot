import SwiftUI
import ZEPilotCore

struct OverviewView: View {
    @Environment(AppModel.self) private var model
    @Environment(Navigation.self) private var navigation
    @State private var path = NavigationPath()

    /// The values of this screen that the van does not give all the time.
    private static let demand: Set<String> = Set(KeyValuesSection.ids).union([
        SignalID.chargeStatus, SignalID.mainsPower, SignalID.pilotCurrent,
    ])

    var body: some View {
        NavigationStack(path: $path) {
            List {
                AsleepSection()
                HeroSection()
                ChargingSection()
                if model.connection.hasSession {
                    PowerSection()
                    KeyValuesSection { path.append(ValueRoute(readingId: $0)) }
                }
                AllValuesSection()
            }
            .navigationTitle("Overview")
            .toolbar {
                StatusToolbar(showsAdapter: true)
                ToolbarSpacer(.fixed, placement: .topBarTrailing)
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Settings", systemImage: "gearshape") { navigation.sheet = .settings }
                }
            }
            .valueDestinations()
            .navigationDestination(for: SignalCategory.self) { CategoryView(category: $0) }
            .navigationDestination(for: AllValuesRoute.self) { _ in AllValuesView() }
            .demands(Self.demand)
        }
    }
}

/// The app only listens while the van sleeps: say so, or it looks broken.
private struct AsleepSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if case .vehicleAsleep = model.connection.state {
            Section {
                Label {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("The van is asleep").font(.headline)
                        Text("Switch on the ignition or start a charge. Until then ZE Pilot only listens, so that it does not wake the van.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                } icon: {
                    Image(systemName: "moon.zzz.fill").foregroundStyle(.indigo)
                }
                .accessibilityElement(children: .combine)
            }
        }
    }
}

private struct ChargingSection: View {
    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        let connection = model.connection
        let isCharging = connection.activity == .charging
        let isPlugged = (connection.values[SignalID.plug].value ?? 0) != 0
        if isCharging || isPlugged {
            Section {
                ChargeStateRow()
                ChargeValueRow(id: SignalID.mainsPower)
                if isCharging, let minutes = connection.values[SignalID.timeLeft].value {
                    Label("\(formatter.duration(minutes: minutes)) to a full charge", systemImage: "clock")
                }
                if let energy = connection.energyAdded {
                    LabeledContent {
                        Text(formatter.format(energy, unit: "kWh", decimals: 2).text).monospacedDigit()
                    } label: {
                        Text("Energy added")
                        Text("Calculated since you connected")
                    }
                }
                ChargeValueRow(id: SignalID.pilotCurrent)
            } header: {
                Text(isCharging ? "Charging" : "Charging cable")
            }
        }
    }
}

/// What the charge is doing: the status the van broadcasts, else the mode of the motor controller.
private struct ChargeStateRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let status = model.connection.values[SignalID.chargeStatus]
        let store = status.isCurrent ? status : model.connection.values[SignalID.chargeMode]
        if let signal = model.library.signal(store.id) {
            NavigationLink(value: ValueRoute(readingId: store.id)) {
                Label {
                    ValueText(store: store, signal: signal, showsReason: false).font(.headline)
                } icon: {
                    Image(systemName: "ev.plug.ac.type.2").foregroundStyle(.green)
                }
            }
        }
    }
}

/// A value of the charge, only once the van gave it.
private struct ChargeValueRow: View {
    let id: String

    @Environment(AppModel.self) private var model

    var body: some View {
        if model.connection.values[id].isCurrent, let signal = model.library.signal(id) {
            ValueRow(signal: signal)
        }
    }
}

private struct PowerSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Section("Power") {
            PowerBar(power: model.connection.values[SignalID.power].value)
        }
    }
}

struct AllValuesRoute: Hashable {}

private struct AllValuesSection: View {
    var body: some View {
        Section("All values") {
            NavigationLink(value: AllValuesRoute()) { Label("Search", systemImage: "magnifyingglass") }
            ForEach(SignalCategory.shown, id: \.self) { category in
                NavigationLink(value: category) {
                    Label { Text(category.name) } icon: { Image(systemName: category.symbol) }
                }
            }
        }
    }
}
