/// Finds out which version of a computer is fitted, from its own answers. The version of the van
/// says nothing sure about it: parts are replaced, and packs are swapped.
enum LayoutDetector {
    /// The computer could not be asked properly. Try again later rather than conclude.
    struct Inconclusive: Error {}

    /// Asks the first probe of every layout, then the second ones.
    /// - Returns: the id of the layout, or nil when the computer answered but none matches.
    static func detect(
        _ ecu: EcuDefinition,
        isolation: isolated (any Actor)? = #isolation,
        ask: ([UInt8]) async throws -> DiagnosticReply
    ) async throws -> String? {
        var answers: [[UInt8]: DiagnosticReply] = [:]
        let rounds = ecu.layouts.map(\.probes.count).max() ?? 0
        for round in 0..<rounds {
            for layout in ecu.layouts where round < layout.probes.count {
                let probe = layout.probes[round]
                let answer: DiagnosticReply
                if let known = answers[probe.send] {
                    answer = known
                } else {
                    answer = try await ask(probe.send)
                    answers[probe.send] = answer
                }
                switch answer {
                case .positive(let data): if probe.matches(data) { return layout.id }
                case .negative(let code) where code.meansUnsupported: continue
                case .negative, .mismatch, .pending: throw Inconclusive()
                }
            }
        }
        return nil
    }
}
