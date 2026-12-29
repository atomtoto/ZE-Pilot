import Foundation

/// The command side of an ELM327: its settings, and the text it answers to each line.
struct ElmEmulator {
    enum Response {
        case lines([String])
        /// Write every frame of the van until interrupted.
        case monitor
    }

    private struct Settings {
        var echo = true
        var lineFeeds = false
        var spaces = true
        var headers = false
        /// Whether the adapter handles the length bytes by itself.
        var formats = true
        var header: UInt32?
        /// Only frames with this id are shown.
        var filter: UInt32?
        var flowControlHeader: UInt32?
        var hasFlowControlData = false
        var usesOwnFlowControl = false
    }

    static let banner = "ELM327 v2.3"

    var refusedCommands: Set<String> = []
    var alwaysInsertsSpaces = false
    var alwaysEchoes = false
    /// How many of the next long answers lose their last frame.
    var longAnswersToCut = 0

    private var settings = Settings()

    var echoes: Bool { settings.echo || alwaysEchoes }
    var lineEnd: String { settings.lineFeeds ? "\r\n" : "\r" }
    private var separator: String { settings.spaces || alwaysInsertsSpaces ? " " : "" }

    /// - Parameter line: in upper case, without spaces.
    mutating func run(_ line: String, van: inout SimulatedVan, at time: TimeInterval) -> Response {
        if refusedCommands.contains(where: { line.hasPrefix($0) }) { return .lines(["?"]) }
        if line.hasPrefix("AT") { return runCommand(String(line.dropFirst(2)), van: van, at: time) }
        return .lines(transmit(line, van: &van, at: time))
    }

    /// The frames to show while monitoring, one per line.
    func monitorLines(van: SimulatedVan, at time: TimeInterval) -> [String] {
        van.broadcastFrames(at: time)
            .filter { settings.filter == nil || $0.id == settings.filter }
            .map(show)
    }

    // MARK: AT commands

    private mutating func runCommand(_ command: String, van: SimulatedVan, at time: TimeInterval) -> Response {
        switch command {
        case "Z", "WS":
            settings = Settings()
            return .lines(["", Self.banner])
        case "I": return .lines([Self.banner])
        case "@1": return .lines(["ZE Pilot demo adapter"])
        case "RV": return .lines([String(format: "%.1fV", van.model(at: time).lowVoltage)])
        case "DP": return .lines(["ISO 15765-4 (CAN 11/500)"])
        case "DPN": return .lines(["6"])
        case "IGN": return .lines([van.scenario == .asleep ? "OFF" : "ON"])
        case "MA": return .monitor
        case "AR", "CRA":
            settings.filter = nil
            return .lines(["OK"])
        default: return .lines([change(command) ? "OK" : "?"])
        }
    }

    /// Applies a setting. Returns false when it is unknown or not possible now.
    private mutating func change(_ command: String) -> Bool {
        switch command {
        case "E0", "E1": settings.echo = command.hasSuffix("1")
        case "L0", "L1": settings.lineFeeds = command.hasSuffix("1")
        case "S0", "S1": settings.spaces = command.hasSuffix("1")
        case "H0", "H1": settings.headers = command.hasSuffix("1")
        case "CAF0", "CAF1": settings.formats = command.hasSuffix("1")
        case "AL", "AT0", "AT1", "AT2", "SP6": break
        case "FCSM0": settings.usesOwnFlowControl = false
        case "FCSM1":
            // A real adapter wants the id and the data before it is told to use them.
            guard settings.flowControlHeader != nil, settings.hasFlowControlData else { return false }
            settings.usesOwnFlowControl = true
        default: return changeWithArgument(command)
        }
        return true
    }

    private mutating func changeWithArgument(_ command: String) -> Bool {
        func id(after prefix: String) -> UInt32? {
            command.hasPrefix(prefix) ? Hex.number(command.dropFirst(prefix.count)) : nil
        }
        if let header = id(after: "FCSH") {
            settings.flowControlHeader = header
        } else if let filter = id(after: "CRA") {
            settings.filter = filter
        } else if let header = id(after: "SH") {
            settings.header = header
        } else if command.hasPrefix("FCSD") {
            settings.hasFlowControlData = true
        } else if id(after: "ST") == nil {
            return false
        }
        return true
    }

    // MARK: Requests

    private mutating func transmit(_ line: String, van: inout SimulatedVan, at time: TimeInterval) -> [String] {
        // An odd digit at the end is the number of frames to wait for.
        let expected = line.count.isMultiple(of: 2) ? nil : line.last.flatMap(\.hexDigitValue)
        guard let bytes = Hex.bytes(expected == nil ? line : String(line.dropLast())), !bytes.isEmpty else { return ["?"] }
        guard let header = settings.header, let request = requestBytes(bytes),
              let answer = van.answer(request, to: header, at: time),
              settings.filter == nil || settings.filter == answer.rx else { return ["NO DATA"] }

        var frames = IsoTpSegmenter.frames(answer.message, id: answer.rx)
        if frames.count > 1 {
            if !letsLongAnswersThrough(from: answer.rx, to: header) {
                frames = [frames[0]]
            } else if longAnswersToCut > 0 {
                longAnswersToCut -= 1
                frames.removeLast()
            }
        }
        if let expected { frames = Array(frames.prefix(expected)) }
        return settings.headers || !settings.formats ? frames.map(show) : showWithoutHeaders(answer.message)
    }

    /// What the computer receives: a line without a correct length byte is not a message.
    private func requestBytes(_ bytes: [UInt8]) -> [UInt8]? {
        if settings.formats { return bytes }
        guard Int(bytes[0]) == bytes.count - 1, bytes.count > 1 else { return nil }
        return Array(bytes.dropFirst())
    }

    /// A computer only sends the rest of a long answer when told to on its own id. Left to itself,
    /// the adapter uses the id of the answer minus 8, as STN chips do.
    private func letsLongAnswersThrough(from rx: UInt32, to tx: UInt32) -> Bool {
        settings.usesOwnFlowControl ? settings.flowControlHeader == tx : rx - 8 == tx
    }

    private func show(_ frame: CanFrame) -> String {
        let id = settings.headers ? [Hex.canId(frame.id)] : []
        return (id + frame.data.map { Hex.string([$0]) }).joined(separator: separator)
    }

    /// `0:616100105F90`: the way messages look without their CAN ids.
    private func showWithoutHeaders(_ message: [UInt8]) -> [String] {
        func text(_ bytes: some Sequence<UInt8>) -> String {
            bytes.map { Hex.string([$0]) }.joined(separator: separator)
        }
        guard message.count > 7 else { return [text(message)] }
        let padded = message + [UInt8](repeating: 0, count: (6 - message.count % 7 + 7) % 7)
        let starts = [0] + stride(from: 6, to: padded.count, by: 7)
        let segments = starts.enumerated().map { index, start in
            String(index & 0x0F, radix: 16, uppercase: true) + ":" + separator
                + text(padded[start..<min(padded.count, start + (start == 0 ? 6 : 7))])
        }
        return [Hex.canId(UInt32(message.count))] + segments
    }
}

/// Cuts a message into CAN frames, as a computer does (ISO 15765-2).
enum IsoTpSegmenter {
    private static let padding: UInt8 = 0xFF

    static func frames(_ message: [UInt8], id: UInt32) -> [CanFrame] {
        func frame(_ bytes: [UInt8]) -> CanFrame {
            CanFrame(id: id, data: bytes + [UInt8](repeating: padding, count: 8 - bytes.count))
        }
        guard message.count > 7 else { return [frame([UInt8(message.count)] + message)] }
        let first = frame([0x10 | UInt8(message.count >> 8), UInt8(message.count & 0xFF)] + message.prefix(6))
        let rest = stride(from: 6, to: message.count, by: 7).enumerated().map { index, start in
            frame([0x20 | UInt8((index + 1) & 0x0F)] + message[start..<min(message.count, start + 7)])
        }
        return [first] + rest
    }
}
