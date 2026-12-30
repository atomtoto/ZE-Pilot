import SwiftUI
import ZEPilotCore

struct BatteryView: View {
    static let summary = [
        SignalID.soc, SignalID.soh, SignalID.voltage, SignalID.current, SignalID.power, SignalID.energy,
        SignalID.insulation, "battery.insulationResistance", SignalID.contactors,
    ]
    static let temperatures = [
        SignalID.batteryTemperature, SignalID.warmestPoint, "lbc.temperatureMin", "lbc.temperatureMean", "lbc.temperatureMax",
    ]
    /// In pairs: the same limit as the motor controller, then the battery computer, report it.
    /// A pair that agrees takes one line.
    static let limits = ["battery.dischargeLimit", "lbc.outputLimit", "battery.chargeLimit", "lbc.inputLimit", "lbc.chargeLimit"]
    static let counters = [
        "lbc.normalCharges", "lbc.quickCharges", "lbc.fullCharges", "lbc.partialCharges",
        SignalID.consumedTotal, "lbc.energyTotal", "lbc.distance",
    ]

    @Environment(AppModel.self) private var model
    @State private var isSharing = false

    var body: some View {
        NavigationStack {
            List {
                if model.connection.hasSession {
                    SummarySection()
                    CellsSections()
                    TemperaturesSection()
                    ValuesSection(title: "Limits", ids: Self.limits)
                    ValuesSection(title: "Charge counters", ids: Self.counters)
                    LastChargesSection()
                    Section {
                        Button("Share a Battery Report", systemImage: "square.and.arrow.up") { isSharing = true }
                            .disabled(!model.connection.isConnected)
                    }
                }
            }
            .overlay { if !model.connection.hasSession { NotConnectedView() } }
            .navigationTitle("Battery")
            .toolbar { StatusToolbar() }
            .valueDestinations()
            .sheet(isPresented: $isSharing) { BatteryReportSheet() }
            .demands(demand)
        }
    }

    /// Every value of the battery, because the report lists them all.
    private var demand: Set<String> {
        Set(model.library.signals(in: .battery).map(\.id)).union(Self.counters).union(Self.limits)
            .union(SignalID.ChargeLog.all).union([SignalID.vin])
    }
}

private struct SummarySection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            ForEach(BatteryView.summary, id: \.self) { id in
                if let signal = model.library.signal(id) { ValueRow(signal: signal) }
            }
            LabeledContent("Battery type") { Text(typeName).foregroundStyle(.primary) }
        } header: {
            Text("Summary")
        } footer: {
            if model.connection.layouts["lbc"] == .unrecognized {
                Text("Battery type not recognised. Its detailed values are not shown.")
            }
        }
    }

    private var typeName: String {
        if let name = model.batteryTypeName { return name }
        return String(localized: model.connection.layouts["lbc"] == .unrecognized ? "Not recognised" : "Not read yet")
    }
}

/// A list of values that disappears when this battery gives none of them. A value two computers
/// agree on appears once.
private struct ValuesSection: View {
    let title: LocalizedStringResource
    let ids: [String]

    @Environment(AppModel.self) private var model

    var body: some View {
        let offered = ids.compactMap(model.library.signal).filter { $0.isOffered(for: model.connection.layouts) }
        let distinct = model.library.definition.distinctValues(offered.map(\.id)) { model.connection.values[$0].value }
        let signals = offered.filter { distinct.ids.contains($0.id) }
        if !signals.isEmpty {
            Section {
                ForEach(signals) { signal in
                    ValueRow(signal: signal, detail: distinct.differing.contains(signal.id) ? computer(of: signal) : nil)
                }
            } header: {
                Text(title)
            }
        }
    }

    private func computer(of signal: SignalInfo) -> String? {
        let ecuId = signal.origins(for: model.connection.layouts).first?.ecuId
        return ecuId.flatMap(model.library.definition.ecu)?.name.local
    }
}

private struct TemperaturesSection: View {
    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let signals = BatteryView.temperatures.compactMap(model.library.signal).filter { $0.isOffered(for: model.connection.layouts) }
        Section("Temperatures") {
            ForEach(signals) { ValueRow(signal: $0) }
            if let module = model.library.signal(SignalID.module) {
                let sensors = module.elementNumbers.compactMap { number in
                    model.connection.values[module.readingId(number)].value.map { (number: number, value: $0) }
                }
                if !sensors.isEmpty {
                    LazyVGrid(
                        columns: [typeSize.isAccessibilitySize ? GridItem(.flexible()) : GridItem(.adaptive(minimum: 92))], spacing: 12
                    ) {
                        ForEach(sensors, id: \.number) { sensor in
                            VStack(spacing: 2) {
                                Text(module.elementName(sensor.number)).font(.caption).foregroundStyle(.secondary)
                                Text(formatter.format(sensor.value, of: module).text).fontWeight(.medium).monospacedDigit()
                            }
                            .accessibilityElement(children: .combine)
                        }
                    }
                    .padding(.vertical, 6)
                }
            }
        }
    }
}

private struct LastChargesSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let count = model.library.signal(SignalID.ChargeLog.soc)?.elementNumbers.count ?? 0
        let charges = PastCharge.list(values: model.connection.values, count: count)
        Section {
            if charges.isEmpty {
                Text("The van has not reported any charge.").foregroundStyle(.secondary)
            }
            ForEach(charges) { ChargeRow(charge: $0) }
        } header: {
            Text("Last charges")
        } footer: {
            // The distances come from this counter, not from the dashboard's.
            if !charges.isEmpty, let note = model.library.signal(SignalID.motorControllerOdometer)?.origins.first?.signal.note {
                Text(verbatim: "\(model.library.signal(SignalID.motorControllerOdometer)?.name.local ?? ""). \(note.local)")
            }
        }
    }
}

private struct ChargeRow: View {
    let charge: PastCharge

    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        LabeledContent {
            VStack(alignment: typeSize.valueAlignment, spacing: 2) {
                if let type = text(charge.type, SignalID.ChargeLog.type) { Text(type) }
                if let temperature = text(charge.temperature, SignalID.ChargeLog.temperature) {
                    Label(temperature, systemImage: "thermometer.medium").labelStyle(.compact)
                }
            }
            .font(.subheadline)
        } label: {
            Text(text(charge.soc, SignalID.ChargeLog.soc) ?? ValueFormatter.nothing).font(.headline).monospacedDigit()
            VStack(alignment: .leading, spacing: 2) {
                if let end = text(charge.end, SignalID.ChargeLog.end) { Text(end) }
                if let duration = text(charge.duration, SignalID.ChargeLog.duration) { Text("Lasted \(duration)") }
                if let distance = charge.distance {
                    Text("\(formatter.format(distance, unit: "km", decimals: 0).text) after the previous charge")
                }
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func text(_ value: Double?, _ id: String) -> String? {
        guard let value, let signal = model.library.signal(id) else { return nil }
        return formatter.format(value, of: signal).text
    }
}
