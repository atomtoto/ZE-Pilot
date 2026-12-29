import SwiftUI
import ZEPilotCore

struct ComputersView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        List(model.library.definition.ecus) { ecu in
            NavigationLink(value: DiagnosticsRoute.computer(ecu)) {
                LabeledContent {
                    switch model.hasAnswered(ecu) {
                    case true?: Image(systemName: "checkmark.circle.fill").foregroundStyle(.green).accessibilityLabel("Answered")
                    case false?: Text("No answer")
                    case nil: EmptyView()
                    }
                } label: {
                    Text(ecu.name.local)
                    Text(verbatim: ecu.addresses).monospacedDigit()
                }
            }
        }
        .navigationTitle("Computers")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private extension EcuDefinition {
    /// The addresses of the requests and of the answers.
    var addresses: String { [tx, rx].map { String($0, radix: 16, uppercase: true) }.joined(separator: " → ") }
}

struct ComputerView: View {
    let ecu: EcuDefinition

    @Environment(AppModel.self) private var model

    var body: some View {
        List {
            Section {
                LabeledContent("Address", value: ecu.addresses)
                if !ecu.layouts.isEmpty { LabeledContent("Type", value: layoutName) }
            }
            IdentificationSection(ecu: ecu)
        }
        .navigationTitle(ecu.name.local)
        .navigationBarTitleDisplayMode(.inline)
    }

    private var layoutName: String {
        switch model.connection.layouts[ecu.id] {
        case .known(let id): ecu.layouts.first { $0.id == id }?.name.local ?? id
        case .unrecognized: String(localized: "Not recognised")
        case nil: String(localized: "Not read yet")
        }
    }
}

/// What the computer says about itself, asked when the owner wants it.
private struct IdentificationSection: View {
    let ecu: EcuDefinition

    @Environment(AppModel.self) private var model
    @State private var fields: [String: String]?
    @State private var problem: LocalizedStringResource?
    @State private var isReading = false

    var body: some View {
        let identification = model.library.definition.identification
        Section {
            if ecu.hasIdentification {
                if let fields {
                    ForEach(identification.fields, id: \.id) { field in
                        LabeledContent { Text(fields[field.id] ?? ValueFormatter.nothing).monospaced().textSelection(.enabled) } label: {
                            Text(Self.name(of: field.id))
                        }
                    }
                }
                if isReading {
                    ProgressView()
                } else {
                    Button("Read the Identification", systemImage: "person.text.rectangle") { Task { await read() } }
                        .disabled(!model.connection.isConnected)
                }
                if let problem { Text(problem).foregroundStyle(.secondary) }
            } else {
                Text("This computer does not offer it").foregroundStyle(.secondary)
            }
        } header: {
            Text("Identity")
        }
    }

    private func read() async {
        let identification = model.library.definition.identification
        isReading = true
        problem = nil
        defer { isReading = false }
        do {
            switch try await model.connection.exclusive({ [ecu] in try await $0.request(ecu, identification.send) }) {
            case .positive(let data):
                // The echo of the request, `61 80`, is not part of the answer.
                fields = identification.decode(data)
            case .negative(let code): problem = "Refused to answer: \(code.label)"
            case .mismatch: problem = "Answer not understood"
            case .pending: problem = "No answer"
            }
        } catch {
            problem = error.exchangeMessage
        }
    }

    private static func name(of field: String) -> LocalizedStringResource {
        switch field {
        case "partNumber": "Part number"
        case "supplier": "Supplier"
        case "hardware": "Hardware"
        case "software": "Software"
        case "calibration": "Calibration"
        default: "Version"
        }
    }
}
