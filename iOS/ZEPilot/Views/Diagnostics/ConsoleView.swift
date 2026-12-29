import SwiftUI
import ZEPilotCore

struct ConsoleView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let console = model.console
        ScrollViewReader { proxy in
            List {
                Section {
                    if console.entries.isEmpty {
                        ContentUnavailableView("Nothing sent yet", systemImage: "terminal").listRowBackground(Color.clear)
                    }
                    ForEach(console.entries) { ConsoleRow(entry: $0) }
                } footer: {
                    Text("Only requests that read are sent. Anything that writes to the van is refused.")
                }
            }
            .onChange(of: console.entries.count) {
                if let last = console.entries.last { withAnimation { proxy.scrollTo(last.id, anchor: .bottom) } }
            }
        }
        .safeAreaBar(edge: .bottom) { ConsoleInput() }
        .navigationTitle("Console")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                ShareLink(item: console.transcript).disabled(console.entries.isEmpty)
                Button("Clear the Console", systemImage: "trash") { console.clear() }.disabled(console.entries.isEmpty)
            }
        }
        // The bar of the input would cover the tabs.
        .toolbarVisibility(.hidden, for: .tabBar)
    }
}

private struct ConsoleRow: View {
    let entry: ConsoleModel.Entry

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    request
                    Spacer()
                    time
                }
                VStack(alignment: .leading) {
                    request
                    time
                }
            }
            if let ecu = entry.ecu { Text(ecu.name.local).font(.caption).foregroundStyle(.secondary) }
            switch entry.outcome {
            case .waiting: ProgressView()
            case .reply(let text): Text(text).font(.callout.monospaced()).textSelection(.enabled)
            case .message(let message): Text(message).font(.callout).foregroundStyle(.orange)
            }
        }
    }

    private var request: some View { Text(entry.request).font(.body.monospaced().weight(.semibold)) }

    private var time: some View {
        Text(entry.date, format: .dateTime.hour().minute().second())
            .font(.caption)
            .monospacedDigit()
            .foregroundStyle(.secondary)
    }
}

private struct ConsoleInput: View {
    @Environment(AppModel.self) private var model
    @State private var ecuId = ""
    @State private var text = ""
    @FocusState private var isTyping: Bool

    var body: some View {
        let ecus = model.library.definition.ecus
        VStack(alignment: .leading, spacing: 10) {
            Picker("Computer", selection: $ecuId) {
                ForEach(ecus) { Text($0.name.local).tag($0.id) }
            }
            .pickerStyle(.menu)
            HStack(spacing: 10) {
                TextField("Request", text: $text, prompt: Text("Request, for example 222002").font(.body))
                    .font(.body.monospaced())
                    .keyboardType(.asciiCapable)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .submitLabel(.send)
                    .focused($isTyping)
                    .onSubmit(send)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 11)
                    .glassEffect(.regular.interactive())
                Button("Send", systemImage: "arrow.up", action: send)
                    .labelStyle(.iconOnly)
                    .buttonStyle(.accentGlass)
                    .buttonBorderShape(.circle)
                    .controlSize(.large)
                    .disabled(text.isEmpty || !model.connection.isConnected)
            }
        }
        .padding()
        .barTextSize()
        .onAppear { if ecuId.isEmpty { ecuId = ecus.first?.id ?? "" } }
    }

    private func send() {
        guard let ecu = model.library.definition.ecu(ecuId), model.connection.isConnected else { return }
        let request = text
        text = ""
        // Often several requests follow each other.
        isTyping = true
        Task { await model.console.send(request, to: ecu) }
    }
}
