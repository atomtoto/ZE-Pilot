import Foundation

/// A value taken out of a reply, or the fact that the van says it has none.
struct DecodedSignal: Hashable, Sendable {
    let id: String
    let value: Double?
    let text: String?
    /// The bytes it was read from.
    let raw: [UInt8]

    var isValid: Bool { value != nil || text != nil }
}

/// Turns reply bytes into values. It never guesses: anything out of range is invalid.
enum SignalDecoder {
    /// Decodes one signal, or every element of an array. `data` must be long enough for it.
    static func decode(_ signal: SignalDefinition, from data: [UInt8]) -> [DecodedSignal] {
        signal.readingIds.enumerated().map { index, id in
            let start = signal.offset + index * (signal.array?.stride ?? 0)
            let bytes = Array(data[start..<start + signal.length])
            switch signal.kind {
            case .text:
                let text = printableText(bytes)
                return DecodedSignal(id: id, value: nil, text: text.isEmpty ? nil : text, raw: bytes)
            case .number, .state:
                return DecodedSignal(id: id, value: value(of: signal, in: bytes), text: nil, raw: bytes)
            }
        }
    }

    /// The printable ASCII characters, without the spaces around them.
    static func printableText(_ bytes: some Sequence<UInt8>) -> String {
        String(decoding: bytes.filter { (0x20...0x7E).contains($0) }, as: UTF8.self)
            .trimmingCharacters(in: .whitespaces)
    }

    private static func value(of signal: SignalDefinition, in bytes: [UInt8]) -> Double? {
        let raw = rawValue(of: signal, in: bytes)
        guard !signal.invalidRaw.contains(raw) else { return nil }
        if signal.kind == .state {
            return signal.states[raw] == nil ? nil : Double(raw)
        }
        var number = Double(raw)
        if signal.isSigned, raw >> (signal.bitLength - 1) == 1 {
            number -= Double(UInt64(1) << signal.bitLength)
        }
        let value = number * signal.scale + signal.add
        // A limit such as 89.9 has no exact binary form: leave room for rounding, not for a wrong value.
        let tolerance = 1e-9 * max(1, abs(value))
        guard value >= (signal.minimum ?? -.infinity) - tolerance,
              value <= (signal.maximum ?? .infinity) + tolerance else { return nil }
        return value
    }

    private static func rawValue(of signal: SignalDefinition, in bytes: [UInt8]) -> UInt32 {
        let word = bytes.reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        let shifted = word >> (signal.length * 8 - signal.bitOffset - signal.bitLength)
        return UInt32(truncatingIfNeeded: shifted & (1 << signal.bitLength - 1))
    }
}

extension RequestDefinition {
    /// The values of an answer, or nil when its length belongs to another layout.
    func decode(_ data: [UInt8]) -> [DecodedSignal]? {
        guard accepts(length: data.count) else { return nil }
        return signals.flatMap { SignalDecoder.decode($0, from: data) }
    }
}

extension BroadcastDefinition {
    func decode(_ data: [UInt8]) -> [DecodedSignal]? {
        guard data.count >= minimumLength else { return nil }
        return signals.flatMap { SignalDecoder.decode($0, from: data) }
    }
}
