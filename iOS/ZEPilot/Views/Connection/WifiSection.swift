import SwiftUI
import ZEPilotCore

struct WifiSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            ForEach(WifiAddress.all(in: model.library.adapters)) { address in
                Button { model.connect(to: .wifi(host: address.host, port: address.port)) } label: {
                    Label {
                        Text(address.name).foregroundStyle(Color.primary)
                        Text(address.details).foregroundStyle(Color.secondary)
                    } icon: {
                        Image(systemName: "wifi")
                    }
                }
            }
            CustomAddress()
        } header: {
            Text("Wi-Fi")
        } footer: {
            Text("Join the adapter’s Wi-Fi network in the phone’s settings first.")
        }
    }
}

/// Several models share an address: it appears once, with all their names.
struct WifiAddress: Identifiable, Hashable {
    let host: String
    let port: Int
    /// The first model, then the others.
    let names: [String]
    let note: String?

    var id: String { AdapterAddress.text(host: host, port: port) }
    var name: String { names.first ?? id }
    var details: String { ([id] + names.dropFirst() + [note].compactMap(\.self)).joined(separator: "\n") }

    static func all(in catalog: AdapterCatalog) -> [WifiAddress] {
        var order: [String] = []
        var presets: [String: [AdapterCatalog.WifiPreset]] = [:]
        for preset in catalog.wifi {
            let key = AdapterAddress.text(host: preset.host, port: preset.port)
            if presets[key] == nil { order.append(key) }
            presets[key, default: []].append(preset)
        }
        return order.compactMap { key in
            guard let group = presets[key], let first = group.first else { return nil }
            return WifiAddress(
                host: first.host, port: first.port,
                // Brand names have no translation and come back as they are.
                names: group.map { String(localized: String.LocalizationValue($0.name)) },
                note: group.lazy.compactMap(\.note?.local).first
            )
        }
    }
}

private struct CustomAddress: View {
    @Environment(AppModel.self) private var model
    @State private var host = ""
    @State private var port = ""

    var body: some View {
        let address = AdapterAddress.parse(host: host, port: port)
        DisclosureGroup("Other address") {
            LabeledContent("Address") {
                TextField("Address", text: $host, prompt: Text(verbatim: "192.168.0.10"))
                    .keyboardType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .multilineTextAlignment(.trailing)
            }
            LabeledContent("Port") {
                TextField("Port", text: $port, prompt: Text(verbatim: "\(AppSettings.defaultPort)"))
                    .keyboardType(.numberPad)
                    .multilineTextAlignment(.trailing)
            }
            if address == nil, !host.isEmpty {
                Text("Enter an address and a port between 1 and 65535.").font(.footnote).foregroundStyle(.secondary)
            }
            Button("Connect") {
                guard let address else { return }
                model.settings.customHost = address.host
                model.settings.customPort = address.port
                model.connect(to: .wifi(host: address.host, port: address.port))
            }
            .disabled(address == nil)
        }
        .onAppear {
            host = model.settings.customHost
            port = String(model.settings.customPort)
        }
    }
}
