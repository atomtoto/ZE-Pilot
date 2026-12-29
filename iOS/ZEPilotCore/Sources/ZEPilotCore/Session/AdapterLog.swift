import Foundation
import Synchronization

public struct AdapterLogEntry: Hashable, Sendable, CustomStringConvertible {
    public enum Direction: String, Hashable, Sendable {
        case sent, received
    }

    public let date: Date
    public let direction: Direction
    public let text: String

    /// One line of a shared log, with the time in UTC.
    public var description: String {
        let time = date.formatted(.iso8601.time(includingFractionalSeconds: true))
        return "\(time) \(direction == .sent ? ">" : "<") \(text)"
    }
}

/// The last lines exchanged with the adapter, to understand what went wrong.
public final class AdapterLog: Sendable {
    public static let capacity = 500
    /// How the space that interrupts the adapter is written here.
    static let interruption = "(space)"

    private let state = Mutex<[AdapterLogEntry]>([])
    private let identityRequests: [String]
    private let onAppend: @Sendable (AdapterLogEntry) -> Void

    /// - Parameter identityRequests: the requests whose answers must not be shared.
    init(identityRequests: [[UInt8]], onAppend: @escaping @Sendable (AdapterLogEntry) -> Void = { _ in }) {
        self.identityRequests = identityRequests.map(Hex.string)
        self.onAppend = onAppend
    }

    public var entries: [AdapterLogEntry] {
        state.withLock(\.self)
    }

    /// The same lines without the identification number of the van, for sharing.
    public func redacted() -> [AdapterLogEntry] {
        let entries = entries
        var result: [AdapterLogEntry] = []
        var answer: [AdapterLogEntry] = []
        // An answer whose request already left the log may hold a part of the number: hide it.
        var isPrivate = true
        var isIdentityAsked = false
        func endAnswer() {
            let isPrivate = isPrivate || Redaction.holdsVin(answer.map(\.text))
            result += answer.map { entry in
                let text = isPrivate ? Redaction.hidingData(entry.text) : Redaction.hidingVin(entry.text)
                return AdapterLogEntry(date: entry.date, direction: entry.direction, text: text)
            }
            answer = []
        }
        for entry in entries {
            switch entry.direction {
            case .received: answer.append(entry)
            case .sent:
                endAnswer()
                // The answer may come late, after an interruption or a reset: only another
                // question to the van ends it.
                if !isAdapterLine(entry.text) { isIdentityAsked = asksForIdentity(entry.text) }
                isPrivate = isIdentityAsked
                result.append(entry)
            }
        }
        endAnswer()
        return result
    }

    func append(_ text: String, _ direction: AdapterLogEntry.Direction, at date: Date) {
        let entry = AdapterLogEntry(date: date, direction: direction, text: text)
        state.withLock { entries in
            entries.append(entry)
            if entries.count > Self.capacity { entries.removeFirst(entries.count - Self.capacity) }
        }
        onAppend(entry)
    }

    private func isAdapterLine(_ line: String) -> Bool {
        line == Self.interruption || ElmReplyParser.isAdapterCommand(line)
    }

    /// The request is sent with or without its length byte.
    private func asksForIdentity(_ command: String) -> Bool {
        identityRequests.contains { command.hasPrefix($0) || command.dropFirst(2).hasPrefix($0) }
    }
}

private enum Redaction {
    private static let vinLength = 17

    /// Whether an answer spells a number of 17 letters and digits, whatever was asked: the console
    /// can ask for it in ways the definition does not know.
    static func holdsVin(_ lines: [String]) -> Bool {
        let bytes = ElmReplyParser.frames(in: lines.map { $0 + "\r" }.joined()).flatMap { frame -> ArraySlice<UInt8> in
            // The first bytes of a frame only number it.
            let isFirstOfMany = frame.data.first.map { $0 >> 4 == 1 } ?? false
            return frame.data.dropFirst(isFirstOfMany ? 2 : 1)
        }
        var run = 0
        for byte in bytes {
            let isDigitOrCapital = (0x30...0x39).contains(byte) || (0x41...0x5A).contains(byte)
            run = isDigitOrCapital ? run + 1 : 0
            if run == vinLength { return true }
        }
        return false
    }

    /// Keeps the CAN id, which helps to understand the exchange, and hides the bytes.
    static func hidingData(_ line: String) -> String {
        let digits = line.filter { $0 != " " && $0 != ":" }
        guard digits.count > 3, Hex.isHex(digits) else { return hidingVin(line) }
        return digits.prefix(3) + String(repeating: "*", count: digits.count - 3)
    }

    /// Hides a number of 17 letters and digits written as text. Frames never look like one: they
    /// only hold the letters A to F.
    static func hidingVin(_ line: String) -> String {
        line.replacing(/[A-Za-z0-9]+/) { match in
            let word = match.output
            return word.count == vinLength && !Hex.isHex(word) ? String(repeating: "*", count: vinLength) : String(word)
        }
    }
}
