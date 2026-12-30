import SwiftUI
import ZEPilotCore

/// Connects to an adapter or to the demo, and tells how the connection is doing.
struct ConnectionSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var showsSocketPhoto = false

    var body: some View {
        let connection = model.connection
        NavigationStack {
            List {
                if connection.hasSession {
                    if case .connecting(let step) = connection.state {
                        ConnectingSection(current: step)
                    } else {
                        SessionSection()
                    }
                    if connection.isDemo { DemoSection() }
                } else {
                    if let problem = connection.problem { FailureSection(problem: problem) }
                    LastAdapterSection()
                    BluetoothSections { showsSocketPhoto = true }
                    WifiSection()
                    DemoSection()
                }
            }
            .animation(.default, value: connection.hasSession)
            .navigationTitle(connection.hasSession ? "Connection" : "Connect to the Van")
            .navigationBarTitleDisplayMode(.inline)
            // Not on the link: it goes away as soon as an adapter is found.
            .fullScreenCover(isPresented: $showsSocketPhoto) { SocketPhotoView() }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
            }
        }
        // Once the van answers, or is known to sleep, there is nothing left to do here.
        .onChange(of: connection.state) { old, new in
            guard case .connecting = old else { return }
            switch new {
            case .connected, .vehicleAsleep: dismiss()
            case .disconnected, .connecting, .reconnecting, .failed: break
            }
        }
    }
}

private struct ConnectingSection: View {
    let current: ConnectionStep

    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            ForEach(ConnectionStep.all, id: \.self) { StepRow(step: $0, current: current) }
        } header: {
            if let adapter = model.connection.adapter { Text(adapter.name) }
        }
        Section {
            Button("Cancel", role: .cancel) { model.connection.disconnect() }
        }
    }
}

private struct StepRow: View {
    let step: ConnectionStep
    let current: ConnectionStep

    var body: some View {
        let steps = ConnectionStep.all
        let isDone = (steps.firstIndex(of: step) ?? 0) < (steps.firstIndex(of: current) ?? 0)
        Label {
            Text(step.name).foregroundStyle(step == current || isDone ? .primary : .secondary)
        } icon: {
            if step == current {
                ProgressView()
            } else {
                Image(systemName: isDone ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(isDone ? AnyShapeStyle(.green) : AnyShapeStyle(.tertiary))
            }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct SessionSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let connection = model.connection
        Section {
            if let adapter = connection.adapter {
                LabeledContent("Adapter", value: adapter.name)
                LabeledContent("Link") { Text(adapter.linkName) }
            }
            SocketVoltageRow()
            LabeledContent("Status") { Text(connection.statusText) }
        }
        Section {
            Button("Disconnect", role: .destructive) { connection.disconnect() }
        }
    }
}

private struct FailureSection: View {
    let problem: ConnectionProblem

    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            VStack {
                ProblemView(problem: problem)
                if let adapter = model.connection.adapter {
                    Button("Try Again") { model.connect(to: adapter) }.buttonStyle(.accentProminent)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.bottom)
        }
    }
}

private struct LastAdapterSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let adapter = model.settings.lastAdapter {
            Section("Last adapter") {
                Button { model.connect(to: adapter) } label: {
                    Label { Text(adapter.name).foregroundStyle(Color.primary) } icon: { Image(systemName: adapter.symbol) }
                }
            }
        }
    }
}

private struct DemoSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            ForEach(DemoScenario.shown, id: \.self) { scenario in
                let isCurrent = model.connection.isDemo && model.connection.adapter == .demo(scenario)
                Button { model.connect(to: .demo(scenario)) } label: {
                    LabeledContent {
                        if isCurrent { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(.tint) }
                    } label: {
                        Label { Text(scenario.name).foregroundStyle(Color.primary) } icon: { Image(systemName: scenario.symbol) }
                    }
                }
                .accessibilityAddTraits(isCurrent ? .isSelected : [])
            }
        } header: {
            Text("Demo")
        } footer: {
            Text("Explore the app with a simulated van. Nothing is real.")
        }
    }
}
