import SwiftUI
import ZEPilotCore

struct BatteryReportSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter
    @Environment(\.dismiss) private var dismiss
    @State private var includesVin = false

    var body: some View {
        let text = BatteryReport(model: model, formatter: formatter, includesVin: includesVin).text
        NavigationStack {
            Form {
                Section {
                    Toggle("Include the vehicle number", isOn: $includesVin)
                        .tint(.green)
                        .disabled(!model.connection.values[SignalID.vin].isCurrent)
                } footer: {
                    Text("The report lists the values read just now and how reliable each one is.")
                }
                Section { Text(text).font(.footnote.monospaced()).textSelection(.enabled) }
            }
            .navigationTitle("Share a Battery Report")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { ShareLink(item: text) }
            }
        }
    }
}
