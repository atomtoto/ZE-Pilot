import Foundation
import Testing
@testable import ZEPilotCore

@Suite(.timeLimit(.minutes(1))) struct AdapterLogTests {
    private static let vin = "VF1DEMO0000000000"

    /// The bytes of the number, wherever a frame boundary falls.
    private func leaks(_ entries: [AdapterLogEntry]) -> Bool {
        let digits = entries.filter { $0.direction == .received }.map { $0.text.replacing(" ", with: "") }
        let hex = Hex.string(Array(Self.vin.utf8))
        let pieces = stride(from: 0, to: hex.count - 7, by: 2).map { String(hex.dropFirst($0).prefix(8)) }
        // "0000" alone says nothing: only look for the pieces with the maker and model.
        return digits.contains { line in pieces.prefix(6).contains { line.contains($0) } || line.contains(Self.vin) }
    }

    @Test(arguments: [false, true])
    func hidesTheIdentificationNumber(withSpaces: Bool) async throws {
        var quirks = SimulatedAdapter.Quirks()
        quirks.insertSpaces = withSpaces
        try await Harness.run(quirks: quirks) { harness in
            try await harness.connect()
            _ = try await harness.request("evc", "2181")
            _ = try await harness.request("evc", "222002")
            let log = harness.session.log
            #expect(leaks(log.entries))
            #expect(!leaks(log.redacted()))
            #expect(log.redacted().contains { $0.text.hasPrefix("7EC*") })
            // Everything else stays readable.
            #expect(log.redacted().last?.text == log.entries.last?.text)
            #expect(log.redacted().map(\.date) == log.entries.map(\.date))
        }
    }

    /// Asked from the console with a request the definition does not know.
    @Test func hidesTheNumberWhateverTheRequest() {
        let log = AdapterLog(identityRequests: [[0x21, 0x81]])
        log.append("0322F190", .sent, at: .now)
        let frames = IsoTpSegmenter.frames([0x62, 0xF1, 0x90] + Array(Self.vin.utf8), id: 0x7EC)
        let lines = frames.map { Hex.canId($0.id) + Hex.string($0.data) }
        for line in lines { log.append(line, .received, at: .now) }
        #expect(log.redacted().map(\.text) == ["0322F190"] + lines.map { _ in "7EC****************" })
    }

    @Test func hidesTheNumberWrittenAsText() {
        let log = AdapterLog(identityRequests: [[0x21, 0x81]])
        log.append("ATI", .sent, at: .now)
        log.append("Van \(Self.vin) here", .received, at: .now)
        log.append("7EC05622002000D7D", .received, at: .now)
        #expect(log.redacted().map(\.text) == ["ATI", "Van ***************** here", "7EC05622002000D7D"])
    }

    /// The answer came after the timeout: the interruption and the reset did not ask for it.
    @Test func hidesALateAnswer() {
        let log = AdapterLog(identityRequests: [[0x21, 0x81]])
        for line in ["022181", AdapterLog.interruption, "ATZ"] { log.append(line, .sent, at: .now) }
        log.append("7EC1013618156463144", .received, at: .now)
        log.append("ELM327 v1.5", .received, at: .now)
        log.append("03222002", .sent, at: .now)
        log.append("7EC056220020D7D0000", .received, at: .now)
        #expect(log.redacted().map(\.text) == [
            "022181", "(space)", "ATZ", "7EC****************", "ELM327 v1.5", "03222002", "7EC056220020D7D0000",
        ])
    }

    /// The request already left the log, but not all of its answer.
    @Test func hidesTheEndOfAnOldAnswer() {
        let log = AdapterLog(identityRequests: [[0x21, 0x81]])
        log.append("022181", .sent, at: .now)
        log.append("7EC1013618156463144", .received, at: .now)
        for _ in 0..<AdapterLog.capacity - 1 { log.append("7EC21454D4F30303030", .received, at: .now) }
        #expect(log.entries.count == AdapterLog.capacity)
        #expect(log.entries.first?.direction == .received)
        #expect(log.redacted().allSatisfy { $0.text == "7EC****************" })
    }

    @Test func keepsTheLastLines() {
        let log = AdapterLog(identityRequests: [])
        for number in 0..<600 { log.append("\(number)", .sent, at: .now) }
        #expect(log.entries.count == 500)
        #expect(log.entries.first?.text == "100")
        #expect(log.entries.last?.text == "599")
    }
}
