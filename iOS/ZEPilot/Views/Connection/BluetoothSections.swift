import SwiftUI
import ZEPilotCore

/// The Bluetooth devices around. The scan runs only while they are on screen.
struct BluetoothSections: View {
    let showSocketPhoto: () -> Void

    @Environment(AppModel.self) private var model
    @State private var showsOthers = false

    var body: some View {
        let bluetooth = model.connection.bluetooth
        let names = model.library.adapters.names
        let known = bluetooth.devices.filter { $0.name.flatMap(names.match) != nil }
        let others = bluetooth.devices.filter { $0.name.flatMap(names.match) == nil }.sorted { $0.signal > $1.signal }
        Section {
            if let problem = bluetooth.availability.problem {
                ProblemView(problem: problem)
            } else {
                ForEach(known) { DeviceRow(device: $0, model: $0.name.flatMap(names.match)) }
                HStack(spacing: 12) {
                    ProgressView()
                    Text("Looking for adapters…").foregroundStyle(.secondary)
                }
                .accessibilityElement(children: .combine)
            }
        } header: {
            Text("Bluetooth")
        } footer: {
            if bluetooth.availability.problem == nil {
                VStack(alignment: .leading, spacing: 6) {
                    if known.isEmpty {
                        Text("Plug the adapter into the diagnostic socket, between the two front seats under a small cover, and switch on the ignition.")
                        Button("See a Photo", action: showSocketPhoto).font(.footnote)
                    }
                    Text("You do not need to pair the adapter in the phone’s settings.")
                }
            }
        }
        .onAppear { bluetooth.startScan() }
        .onDisappear { bluetooth.stopScan() }
        if !others.isEmpty {
            Section {
                DisclosureGroup(isExpanded: $showsOthers) {
                    ForEach(others) { DeviceRow(device: $0, model: nil) }
                } label: {
                    LabeledContent("Other devices") { Text(others.count, format: .number) }
                }
            } footer: {
                if showsOthers { Text("Choose one of these only if you recognise your adapter.") }
            }
        }
    }
}

private struct DeviceRow: View {
    let device: BluetoothCentral.Device
    /// What the name of the device says it is.
    let model: String?

    @Environment(AppModel.self) private var app

    var body: some View {
        let name = device.name ?? String(localized: "Unnamed device")
        Button { app.connect(to: .bluetooth(id: device.id, name: name)) } label: {
            LabeledContent {
                Image(systemName: "cellularbars", variableValue: Double(device.signal + 100) / 50)
                    .accessibilityLabel("Signal \(device.signal) dBm")
            } label: {
                Text(name).foregroundStyle(Color.primary)
                if let model, model != name { Text(model).foregroundStyle(Color.secondary) }
            }
        }
    }
}
