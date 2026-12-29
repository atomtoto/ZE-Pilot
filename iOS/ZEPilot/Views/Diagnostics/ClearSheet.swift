import SwiftUI
import ZEPilotCore

/// Clears the codes of one computer: explain, check the van, ask, then tell what remains.
struct ClearSheet: View {
    @State var clear: ClearModel

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                switch clear.step {
                case .done(let result): ResultSection(result: result)
                case .introduction, .checking, .checked, .clearing:
                    IntroductionSection(ecu: clear.ecu)
                    ChecksSection(clear: clear)
                    if let authorization = clear.authorization { ConfirmSection(clear: clear, authorization: authorization) }
                }
                if let problem = clear.problem {
                    Section {
                        Label { Text(problem) } icon: { Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange) }
                    }
                }
            }
            .navigationTitle("Clear Fault Codes")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close", systemImage: "xmark") { dismiss() }.disabled(clear.isBusy)
                }
            }
        }
        .interactiveDismissDisabled(clear.isBusy)
    }
}

private struct IntroductionSection: View {
    let ecu: EcuDefinition

    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            Text("This erases the faults stored in one computer: \(ecu.name.local). A fault whose cause is still there comes back.")
        }
        Section {
            Text("A garage may need these codes to find the cause. Share the report before you clear them.")
            if let report = model.faults.report {
                ShareLink(item: report.text(.current)) { Label("Share the Report", systemImage: "square.and.arrow.up") }
            }
        }
    }
}

private struct ChecksSection: View {
    let clear: ClearModel

    var body: some View {
        Section {
            switch clear.step {
            case .checked(let preparation):
                ForEach(preparation.checks, id: \.signalId) { CheckRow(check: $0) }
            case .introduction, .checking, .clearing, .done:
                EmptyView()
            }
            switch clear.step {
            case .checking: BusyRow(text: "Checking…")
            case .clearing: BusyRow(text: "Clearing…")
            case .introduction, .checked, .done:
                if clear.authorization == nil {
                    Button("Check the Van", systemImage: "checklist") { Task { await clear.check() } }
                }
            }
        } header: {
            Text("Safety checks")
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                if case .checked(let preparation) = clear.step, preparation.authorization == nil {
                    Text("The codes cannot be cleared now.").fontWeight(.semibold)
                }
                Text("Do this only with the van parked, in P or N, and not charging.")
            }
        }
    }
}

private struct BusyRow: View {
    let text: LocalizedStringResource

    var body: some View {
        HStack(spacing: 12) {
            ProgressView()
            Text(text)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct CheckRow: View {
    let check: ClearCheck

    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        let signal = model.library.signal(check.signalId)
        Label {
            VStack(alignment: .leading) {
                Text(signal?.name.local ?? check.signalId)
                Text(message(signal)).font(.subheadline).foregroundStyle(.secondary)
            }
        } icon: {
            Image(systemName: check.outcome == .passed ? "checkmark.circle.fill" : "xmark.circle.fill")
                .foregroundStyle(check.outcome == .passed ? .green : .red)
        }
        .accessibilityElement(children: .combine)
    }

    private func message(_ signal: SignalInfo?) -> LocalizedStringResource {
        switch check.outcome {
        case .passed: "Passed"
        case .failed(let value): "Not met: \(signal.map { formatter.format(value, of: $0).text } ?? formatter.number(value, decimals: 0))"
        case .unknown: "The van did not answer"
        }
    }
}

private struct ConfirmSection: View {
    let clear: ClearModel
    let authorization: ClearAuthorization

    @State private var isConfirming = false

    var body: some View {
        Section {
            Button("Clear Fault Codes…", systemImage: "eraser", role: .destructive) { isConfirming = true }
                .tint(.red)
                .confirmationDialog(
                    "Clear the codes of “\(clear.ecu.name.local)”?", isPresented: $isConfirming, titleVisibility: .visible
                ) {
                    Button("Clear Codes", role: .destructive) { Task { await clear.clear(authorization) } }
                } message: {
                    Text("This cannot be undone.")
                }
        }
    }
}

private struct ResultSection: View {
    let result: ClearResult

    var body: some View {
        Section {
            Label { Text(message) } icon: {
                Image(systemName: result.accepted ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                    .foregroundStyle(result.accepted ? .green : .orange)
            }
        }
        Section {
            switch result.remaining {
            case .faults(let faults):
                Text("\(faults.count) codes remain")
                ForEach(faults) { fault in
                    VStack(alignment: .leading) {
                        Text(fault.codeText).font(.headline.monospaced())
                        FaultName(fault: fault)
                    }
                }
            case .none, .noAnswer, .refused, .unreadable:
                Text(result.remaining.message)
            }
        }
    }

    private var message: LocalizedStringResource {
        if result.accepted { return "The computer cleared its codes" }
        if let refusal = result.refusal { return "The computer refused: \(refusal.label)" }
        return "The computer did not confirm. Scan again to see its codes."
    }
}
