import Foundation

/// Reads what the adapter wrote before its prompt, however it was set up.
public enum ElmReplyParser {
    private static let banner = "ELM327V"

    /// - Parameter command: what was sent, to recognise its echo and to know whether text or frames
    ///   are expected.
    public static func parse(_ text: String, command: String? = nil) -> ElmReply {
        let command = command.map(squeezed) ?? ""
        let lines = lines(of: text).filter { squeezed($0) != command }
        let compact = lines.map { withoutProgress(squeezed($0)) }

        if !bannerCommands.contains(command), !command.isEmpty, compact.contains(where: { $0.contains(banner) }) {
            return .failure(.adapterRestarted)
        }
        if let failure = compact.lazy.compactMap(ElmFailure.init(line:)).first { return .failure(failure) }
        if isAdapterCommand(command) { return .text(lines) }
        if let payload = segmentedPayload(compact) { return payload }

        let frames = compact.compactMap(frame)
        if !frames.isEmpty { return .frames(frames) }
        if let bytes = compact.lazy.compactMap(Hex.bytes).first(where: { !$0.isEmpty }) { return .payload(bytes) }
        return .text(lines)
    }

    /// The complete frames in a text that may still be arriving, whatever else it holds.
    static func frames(in text: String) -> [CanFrame] {
        guard let end = text.lastIndex(where: { $0.isNewline }) else { return [] }
        return lines(of: String(text[..<end])).compactMap { frame(withoutProgress(squeezed($0))) }
    }

    /// The adapter introduced itself, or reported a voltage dip that reset it.
    static func announcesRestart(_ text: String) -> Bool {
        let text = squeezed(text)
        return text.contains(banner) || text.contains("LVRESET")
    }

    static func isAdapterCommand(_ command: String) -> Bool {
        command.hasPrefix("AT") || command.hasPrefix("ST")
    }

    /// Commands whose normal answer can be the greeting of the adapter. Any other command that gets
    /// it met a restart.
    private static let bannerCommands: Set<String> = [
        "ATZ", "ATWS", "ATI", "AT@1", "AT@2", "STI", "STDI", "STMFR",
    ]

    /// Without the zero bytes some adapters add, and without empty lines.
    private static func lines(of text: String) -> [String] {
        text.replacing("\0", with: "")
            .split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
    }

    private static func squeezed(_ line: String) -> String {
        line.filter { !$0.isWhitespace }.uppercased()
    }

    /// Cuts what the adapter writes while it looks for the network, sometimes glued to the answer.
    private static func withoutProgress(_ line: String) -> String {
        String(line.trimmingPrefix(/SEARCHING\.*|BUSINIT:\.*OK/))
    }

    /// `7EC056220020D7D0000`: an id of 3 digits, or 8 for a 29-bit id, then up to 8 bytes.
    private static func frame(_ line: String) -> CanFrame? {
        guard Hex.isHex(line) else { return nil }
        let idLength = line.count.isMultiple(of: 2) ? 8 : 3
        guard let id = Hex.number(line.prefix(idLength)), id <= 0x1FFF_FFFF,
              let data = Hex.bytes(line.dropFirst(idLength)), (1...8).contains(data.count) else { return nil }
        return CanFrame(id: id, data: data)
    }

    /// `009`, `0:616100105F90`, `1:C8C8C8FFFFFFFF`: a long message without the ids. The last line is
    /// padded, so the length counts.
    private static func segmentedPayload(_ lines: [String]) -> ElmReply? {
        let segments = lines.filter { $0.dropFirst().first == ":" }
        guard !segments.isEmpty else { return nil }
        var bytes: [UInt8] = []
        for (index, segment) in segments.enumerated() {
            guard Hex.number(segment.prefix(1)) == UInt32(index & 0x0F),
                  let part = Hex.bytes(segment.dropFirst(2)) else { return .failure(.dataError) }
            bytes += part
        }
        guard let length = lines.first(where: { $0.count == 3 }).flatMap(Hex.number),
              bytes.count >= length else { return .failure(.dataError) }
        return .payload(Array(bytes.prefix(Int(length))))
    }
}
