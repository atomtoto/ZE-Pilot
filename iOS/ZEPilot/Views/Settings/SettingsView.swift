import SwiftUI
import ZEPilotCore

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        @Bindable var settings = model.settings
        NavigationStack {
            Form {
                Section {
                    VanPicker(selection: $settings.variant)
                } header: {
                    Text("Van")
                } footer: {
                    Text("Tells which values were checked on your van. It does not change how they are read.")
                }
                Section {
                    Toggle(isOn: $settings.connectsAutomatically) {
                        Text("Connect automatically")
                        Text("Connects to the last adapter when you open the app.")
                    }
                    .tint(.green)
                    Picker("Refresh rate", selection: $settings.refreshRate) {
                        Text("Normal").tag(RefreshRate.normal)
                        Text("Slow").tag(RefreshRate.slow)
                    }
                } header: {
                    Text("Connection")
                } footer: {
                    Text("Slow helps with weak adapters.")
                }
                Section("Display") {
                    Picker("Distance", selection: $settings.distance) {
                        Text("Kilometres").tag(DistanceUnit.kilometres)
                        Text("Miles").tag(DistanceUnit.miles)
                    }
                    Picker("Temperature", selection: $settings.temperature) {
                        Text("Celsius").tag(TemperatureUnit.celsius)
                        Text("Fahrenheit").tag(TemperatureUnit.fahrenheit)
                    }
                    Toggle(isOn: $settings.keepsScreenOn) {
                        Text("Keep the screen on")
                        Text("Only while connected.")
                    }
                    .tint(.green)
                    NavigationLink { AppIconView() } label: { Label("App icon", systemImage: "app.grid") }
                }
                AboutSection()
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button { dismiss() } label: {
                        Label("Done", systemImage: "checkmark").foregroundStyle(settings.accent.onFill)
                    }
                    .tint(settings.accent.fill)
                }
            }
        }
    }
}

/// The two versions of the van, with what tells them apart.
struct VanPicker: View {
    @Binding var selection: VehicleVariant

    @Environment(AppModel.self) private var model

    var body: some View {
        Picker("Van", selection: $selection) {
            ForEach(VehicleVariant.allCases, id: \.self) { variant in
                VStack(alignment: .leading) {
                    Text(model.library.definition.variant(variant)?.name ?? "")
                    Text(Self.help(variant)).font(.subheadline).foregroundStyle(.secondary)
                }
                .tag(variant)
            }
        }
        .pickerStyle(.inline)
        .labelsHidden()
    }

    private static func help(_ variant: VehicleVariant) -> LocalizedStringResource {
        switch variant {
        case .ze33: "Sold from 2017, with the 7\u{A0}kW charger"
        case .ze22: "Sold from 2011 to 2017"
        }
    }
}

private struct AboutSection: View {
    var body: some View {
        Section {
            LabeledContent("Version", value: Bundle.main.version)
            SourceLink(title: String(localized: "Source code"), address: "https://github.com/atomtoto/ZE-Pilot")
            NavigationLink { DataSourcesView() } label: {
                VStack(alignment: .leading) {
                    Text("Data sources")
                    Text("Where the requests, scales and fault names come from.").font(.subheadline).foregroundStyle(.secondary)
                }
            }
        } header: {
            Text("About")
        } footer: {
            Text("Independent project, not affiliated with Renault.")
        }
        Section("Privacy") {
            Text("Everything stays on this phone. ZE Pilot sends nothing over the Internet.")
        }
    }
}

private struct DataSourcesView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        List {
            Section("Van") {
                ForEach(model.library.definition.sources) { SourceLink(title: $0.title, address: $0.url) }
            }
            Section("Adapters") {
                ForEach(model.library.adapterSources) { SourceLink(title: $0.title, address: $0.url) }
            }
        }
        .navigationTitle("Data sources")
        .navigationBarTitleDisplayMode(.inline)
    }
}
