import SwiftUI
import ZEPilotCore

struct FaultDetailView: View {
    let fault: Fault

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    Text(fault.codeText).font(.largeTitle.monospaced().bold()).textSelection(.enabled)
                    FaultName(fault: fault).font(.title3)
                    if let failure = fault.failure { Text(failure.local).foregroundStyle(.secondary) }
                    FaultMarks(fault: fault)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            if fault.highVoltage {
                Section {
                    Label {
                        Text("This concerns the high-voltage system. Do not open or touch it: have it checked by a trained workshop.")
                    } icon: {
                        Image(systemName: "bolt.trianglebadge.exclamationmark").foregroundStyle(.orange)
                    }
                }
            }
            ComputerSection(fault: fault)
            // Only this form of answer has bits with a published meaning.
            if fault.failureType != nil { StatusSection(status: fault.status) }
            DetailsSection(fault: fault)
        }
        .navigationTitle(fault.codeText)
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct ComputerSection: View {
    let fault: Fault

    @Environment(AppModel.self) private var model

    var body: some View {
        if let ecu = model.library.definition.ecu(fault.ecuId) {
            Section { LabeledContent("Computer", value: ecu.name.local) }
        }
    }
}

private struct StatusSection: View {
    let status: UInt8

    var body: some View {
        Section("Status") {
            ForEach(FaultStatusBit.allCases.filter { $0.isSet(in: status) }, id: \.self) { bit in
                Label { Text(bit.name) } icon: { Image(systemName: "checkmark") }
            }
        }
    }
}

/// What the computer remembers about the fault: asked when the screen opens.
private struct DetailsSection: View {
    let fault: Fault

    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter
    @State private var details: [FaultDetailKind: Int]?
    @State private var problem: LocalizedStringResource?

    var body: some View {
        Section("Details") {
            if let details {
                if details.isEmpty { Text("The computer gives no details for this fault.").foregroundStyle(.secondary) }
                ForEach(FaultDetailKind.allCases, id: \.self) { kind in
                    if let value = details[kind] {
                        LabeledContent { Text(formatter.text(value, of: kind)).monospacedDigit() } label: { Text(kind.name) }
                    }
                }
            } else if let problem {
                Text(problem).foregroundStyle(.secondary)
            } else {
                ProgressView()
            }
        }
        // Asked again when the app comes back, because leaving it cuts the request short.
        .task(id: model.connection.isPaused) {
            guard details == nil, !model.connection.isPaused else { return }
            problem = nil
            do { details = try await model.faults.details(of: fault) } catch { problem = error.exchangeMessage }
        }
    }
}
