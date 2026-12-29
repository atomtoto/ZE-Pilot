import SwiftUI
import ZEPilotCore

enum DiagnosticsRoute: Hashable {
    case computers, console, adapter
    case computer(EcuDefinition)
    case fault(Fault)
}

struct DiagnosticsView: View {
    @Environment(AppModel.self) private var model
    @State private var clearing: EcuDefinition?
    @State private var path: [DiagnosticsRoute] = []

    var body: some View {
        NavigationStack(path: $path) {
            List {
                ScanSection()
                ForEach(model.faults.results.filter { !$0.faults.isEmpty }) { result in
                    EcuFaultsSection(result: result) { clearing = result.ecu }
                }
                QuietComputersSection()
                ToolsSection()
            }
            .navigationTitle("Diagnostics")
            .toolbar { StatusToolbar() }
            .navigationDestination(for: DiagnosticsRoute.self) { route in
                switch route {
                case .computers: ComputersView()
                case .console: ConsoleView()
                case .adapter: AdapterView()
                case .computer(let ecu): ComputerView(ecu: ecu)
                case .fault(let fault): FaultDetailView(fault: fault)
                }
            }
            // The demo starts or ends: the screens above are about the other van.
            .onChange(of: model.connection.isDemo) { path = [] }
            .sheet(item: $clearing) { ecu in
                ClearSheet(clear: ClearModel(
                    ecu: ecu, definition: model.library.definition, connection: model.connection, faults: model.faults
                ))
            }
        }
    }
}

private struct ScanSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let faults = model.faults
        Section {
            if faults.isScanning {
                if let progress = faults.progress { ScanProgressRow(progress: progress) } else { ProgressView() }
                Button("Cancel", role: .cancel) { faults.cancelScan() }
            } else {
                if faults.report != nil, faults.faultCount == 0 {
                    Label("No fault stored in the computers that answered", systemImage: "checkmark.circle.fill")
                        .symbolRenderingMode(.multicolor)
                }
                Button(faults.report == nil ? "Scan for Faults" : "Scan Again", systemImage: "stethoscope") {
                    faults.startScan(variant: model.settings.variant)
                }
                .disabled(!model.connection.isConnected)
                if let report = faults.report {
                    LabeledContent("Last scan") { Text(report.date, format: .dateTime.day().month().hour().minute()) }
                    ShareLink(item: report.text(.current)) { Label("Share the Report", systemImage: "square.and.arrow.up") }
                }
            }
            if let problem = faults.problem {
                Label { Text(problem) } icon: { Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange) }
            }
        } header: {
            Text("Fault codes")
        } footer: {
            Text(
                model.connection.isConnected
                    ? "Asks every computer of the van for its stored faults. This changes nothing."
                    : "Connect to the van to read its faults."
            )
        }
    }
}

private struct ScanProgressRow: View {
    let progress: ScanProgress

    @Environment(AppModel.self) private var model

    var body: some View {
        ProgressView(value: Double(progress.done), total: Double(max(1, progress.total))) {
            Text("Reading \(model.library.definition.ecu(progress.ecuId)?.name.local ?? progress.ecuId)")
        } currentValueLabel: {
            Text("\(progress.done) of \(progress.total) computers").monospacedDigit()
        }
        .padding(.vertical, 4)
    }
}

/// The faults of one computer, and the way to clear them where the engine allows it.
private struct EcuFaultsSection: View {
    let result: FaultsModel.EcuResult
    let clear: () -> Void

    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            ForEach(result.faults) { fault in
                NavigationLink(value: DiagnosticsRoute.fault(fault)) { FaultRow(fault: fault) }
            }
            if result.isClearable {
                Button("Clear Fault Codes…", systemImage: "eraser", action: clear)
                    .disabled(!model.connection.isConnected || model.faults.isScanning)
            }
        } header: {
            ViewThatFits(in: .horizontal) {
                HStack {
                    Text(result.ecu.name.local)
                    Spacer()
                    Text(result.result.message)
                }
                VStack(alignment: .leading) {
                    Text(result.ecu.name.local)
                    Text(result.result.message)
                }
            }
        } footer: {
            if !result.isClearable { Text("ZE Pilot never clears the codes of this computer. Leave that to a garage.") }
        }
    }
}

private struct FaultRow: View {
    let fault: Fault

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(fault.codeText).font(.headline.monospaced())
            FaultName(fault: fault)
            if let failure = fault.failure { Text(failure.local).font(.subheadline).foregroundStyle(.secondary) }
            FaultMarks(fault: fault)
        }
        .padding(.vertical, 2)
    }
}

struct FaultName: View {
    let fault: Fault

    var body: some View {
        if let title = fault.title {
            Text(title.local)
        } else {
            Text("No published description").foregroundStyle(.secondary)
        }
    }
}

/// Present, stored, high voltage: always a word with the symbol.
struct FaultMarks: View {
    let fault: Fault

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 14) { marks }
            VStack(alignment: .leading, spacing: 4) { marks }
        }
        .font(.footnote.weight(.medium))
        .labelStyle(.compact)
    }

    @ViewBuilder private var marks: some View {
        if fault.isActive { Label("Present now", systemImage: "exclamationmark.circle.fill").foregroundStyle(.red) }
        if fault.isStored { Label("Stored", systemImage: "tray.full").foregroundStyle(.secondary) }
        if fault.highVoltage { Label("High voltage", systemImage: "bolt.trianglebadge.exclamationmark").foregroundStyle(.orange) }
    }
}

/// The computers of the last scan without any fault to show.
private struct QuietComputersSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let quiet = model.faults.results.filter(\.faults.isEmpty)
        if !quiet.isEmpty {
            Section {
                ForEach(quiet) { result in
                    LabeledContent {
                        Text(result.result.message)
                    } label: {
                        Label { Text(result.ecu.name.local) } icon: { icon(result.result) }
                    }
                }
            }
        }
    }

    private func icon(_ result: EcuScanResult) -> some View {
        let isClean = result == EcuScanResult.none
        return Image(systemName: isClean ? "checkmark.circle.fill" : "questionmark.circle")
            .foregroundStyle(isClean ? AnyShapeStyle(.green) : AnyShapeStyle(.secondary))
    }
}

private struct ToolsSection: View {
    var body: some View {
        Section {
            ToolLink(route: .computers, title: "Computers", help: "Addresses and identification of each computer", symbol: "cpu")
            ToolLink(route: .console, title: "Console", help: "Send your own read requests", symbol: "terminal")
            ToolLink(route: .adapter, title: "Adapter", help: "Model, voltage and connection log", symbol: "cable.connector")
        }
    }
}

private struct ToolLink: View {
    let route: DiagnosticsRoute
    let title: LocalizedStringResource
    let help: LocalizedStringResource
    let symbol: String

    var body: some View {
        NavigationLink(value: route) {
            Label {
                Text(title)
                Text(help)
            } icon: {
                Image(systemName: symbol)
            }
        }
    }
}
