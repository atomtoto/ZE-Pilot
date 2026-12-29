import Foundation
import ZEPilotCore

/// The requests the owner typed, and what came back.
@Observable final class ConsoleModel {
    struct Entry: Identifiable {
        enum Outcome {
            case waiting
            /// Bytes or text, exactly as received.
            case reply(String)
            case message(LocalizedStringResource)
        }

        let id = UUID()
        let date: Date
        /// Nil for a command to the adapter itself, and for a text that was not sent.
        let ecu: EcuDefinition?
        let request: String
        var outcome: Outcome
    }

    private(set) var entries: [Entry] = []

    @ObservationIgnored private let inspector: ConsoleGuard
    @ObservationIgnored private let connection: VehicleConnection

    init(definition: VehicleDefinition, connection: VehicleConnection) {
        inspector = ConsoleGuard(policy: definition.policy)
        self.connection = connection
    }

    func clear() { entries = [] }

    func send(_ text: String, to ecu: EcuDefinition) async {
        switch inspector.check(text) {
        case .refused(let refusal):
            add(text, to: nil, outcome: .message(refusal.message))
        case .adapterCommand(let command):
            await run(command.text, to: nil) { try await .reply($0.adapterCommand(command).joined(separator: "\n")) }
        case .vehicleRequest(let bytes):
            await run(Hex.spaced(bytes), to: ecu) { .init(try await $0.request(ecu, bytes)) }
        }
    }

    private func run(
        _ request: String, to ecu: EcuDefinition?, _ work: @escaping @Sendable (ElmSession) async throws -> Entry.Outcome
    ) async {
        let id = add(request, to: ecu, outcome: .waiting)
        let outcome: Entry.Outcome
        do {
            outcome = try await connection.exclusive(work)
        } catch {
            outcome = .message(error.exchangeMessage)
        }
        if let index = entries.firstIndex(where: { $0.id == id }) { entries[index].outcome = outcome }
    }

    @discardableResult
    private func add(_ request: String, to ecu: EcuDefinition?, outcome: Entry.Outcome) -> UUID {
        let entry = Entry(date: .now, ecu: ecu, request: request, outcome: outcome)
        entries.append(entry)
        return entry.id
    }

    /// The history as text, to ask someone for help. The times are in UTC, like those of the connection log.
    var transcript: String {
        entries.map { entry in
            let time = entry.date.formatted(.iso8601.time(includingFractionalSeconds: false))
            let target = entry.ecu.map { " " + $0.id } ?? ""
            return "\(time)\(target) > \(entry.request)\n< \(entry.outcome.text)"
        }.joined(separator: "\n")
    }
}

extension ConsoleModel.Entry.Outcome {
    nonisolated init(_ reply: DiagnosticReply) {
        self = switch reply {
        case .positive(let data): .reply(Hex.spaced(data))
        case .negative(let code): .message("Refused to answer: \(code.label)")
        case .mismatch: .message("Answer not understood")
        case .pending: .message("No answer")
        }
    }

    var text: String {
        switch self {
        case .waiting: "…"
        case .reply(let text): text
        case .message(let message): String(localized: message)
        }
    }
}

extension Hex {
    /// `22 20 02`: easier to read than the engine's compact form.
    nonisolated static func spaced(_ bytes: [UInt8]) -> String {
        bytes.map { string([$0]) }.joined(separator: " ")
    }
}
