/// Writes values into reply bytes: the inverse of `SignalDecoder`. Only the simulator needs it.
enum SignalEncoder {
    /// Writes a number or a state, rounded to the nearest raw value.
    static func write(_ value: Double, as signal: SignalDefinition, element: Int = 0, into data: inout [UInt8]) {
        let scaled = signal.kind == .state ? value : (value - signal.add) / signal.scale
        let range = UInt64(1) << signal.bitLength
        let lowest = signal.isSigned ? -Double(range / 2) : 0
        let highest = lowest + Double(range - 1)
        let raw = Int64(min(max(scaled.rounded(), lowest), highest))
        write(raw: UInt32(truncatingIfNeeded: raw) & UInt32(range - 1), as: signal, element: element, into: &data)
    }

    /// Writes "not available" when the signal has a way to say it, else zero.
    static func writeUnavailable(_ signal: SignalDefinition, element: Int = 0, into data: inout [UInt8]) {
        if let raw = signal.invalidRaw.first {
            write(raw: raw, as: signal, element: element, into: &data)
        } else if signal.kind == .number {
            write(0, as: signal, element: element, into: &data)
        }
    }

    static func write(_ text: String, as signal: SignalDefinition, into data: inout [UInt8]) {
        for (index, byte) in text.utf8.prefix(signal.length).enumerated() {
            data[signal.offset + index] = byte
        }
    }

    /// Changes the bits of the signal only: its bytes may hold others.
    private static func write(raw: UInt32, as signal: SignalDefinition, element: Int, into data: inout [UInt8]) {
        let start = signal.offset + element * (signal.array?.stride ?? 0)
        let shift = signal.length * 8 - signal.bitOffset - signal.bitLength
        let mask = (UInt64(1) << signal.bitLength - 1) << shift
        var word = data[start..<start + signal.length].reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        word = word & ~mask | (UInt64(raw) << shift & mask)
        for index in (0..<signal.length).reversed() {
            data[start + index] = UInt8(word & 0xFF)
            word >>= 8
        }
    }
}
