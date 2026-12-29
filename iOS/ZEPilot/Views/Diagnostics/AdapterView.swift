import SwiftUI
import ZEPilotCore

struct AdapterView: View {
    @Environment(AppModel.self) private var model
    @State private var log: [AdapterLogEntry] = []

    var body: some View {
        List {
            AdapterSection()
            Section {
                if log.isEmpty {
                    Text("The log is empty").foregroundStyle(.secondary)
                } else {
                    // Plain text rather than hundreds of rows: it is there to be copied or shared.
                    Text(log.suffix(60).map(\.description).joined(separator: "\n"))
                        .font(.caption.monospaced())
                        .textSelection(.enabled)
                    ShareLink(item: log.map(\.description).joined(separator: "\n")) {
                        Label("Share", systemImage: "square.and.arrow.up")
                    }
                }
            } header: {
                Text("Connection log")
            } footer: {
                Text("The vehicle number is hidden. Share it to get help with an adapter.")
            }
        }
        .navigationTitle("Adapter")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { log = model.connection.log }
        .task { log = model.connection.log }
    }
}

private struct AdapterSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let connection = model.connection
        let info = connection.adapterInfo
        Section {
            if let adapter = connection.adapter {
                LabeledContent("Name", value: adapter.name)
                LabeledContent("Link") { Text(adapter.linkName) }
            } else {
                Text("Not connected").foregroundStyle(.secondary)
            }
            if let info {
                LabeledContent("Firmware", value: info.elmVersion)
                if let chip = info.stn ?? info.deviceDescription { LabeledContent("Chip", value: chip) }
                SocketVoltageRow()
                LabeledContent("Refused commands") {
                    if info.refusedCommands.isEmpty {
                        Text("None")
                    } else {
                        Text(info.refusedCommands.joined(separator: ", ")).monospaced()
                    }
                }
            }
        }
    }
}
