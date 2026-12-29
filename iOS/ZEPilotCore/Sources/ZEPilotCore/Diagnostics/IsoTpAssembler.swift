public enum IsoTpError: Error, Hashable, Sendable {
    /// A frame of a long message is missing.
    case unexpectedSequence
    /// The message stopped before its declared length.
    case incomplete(expected: Int, received: Int)
    /// Not an ISO 15765-2 frame.
    case malformed
}

/// Rebuilds the messages a computer cut into CAN frames (ISO 15765-2).
public enum IsoTpAssembler {
    private struct LongMessage {
        let length: Int
        var bytes: [UInt8]
        var nextSequence: UInt8 = 1

        var isComplete: Bool { bytes.count >= length }
        var error: IsoTpError { .incomplete(expected: length, received: bytes.count) }
    }

    /// The messages of one computer, in order. Frames of the others are ignored.
    public static func assemble(_ frames: [CanFrame], from id: UInt32) throws(IsoTpError) -> [[UInt8]] {
        var messages: [[UInt8]] = []
        var current: LongMessage?
        for frame in frames where frame.id == id {
            guard let control = frame.data.first else { throw .malformed }
            switch control >> 4 {
            case 0:
                if let current { throw current.error }
                let length = Int(control)
                guard length > 0, frame.data.count > length else { throw .malformed }
                messages.append(Array(frame.data[1...length]))
            case 1:
                if let current { throw current.error }
                guard frame.data.count == 8 else { throw .malformed }
                let length = Int(control & 0x0F) << 8 | Int(frame.data[1])
                guard length > 7 else { throw .malformed }
                current = LongMessage(length: length, bytes: Array(frame.data[2...]))
            case 2:
                guard var message = current else { throw .malformed }
                guard control & 0x0F == message.nextSequence else { throw .unexpectedSequence }
                message.bytes += frame.data.dropFirst()
                message.nextSequence = (message.nextSequence + 1) & 0x0F
                // The last frame is padded: only the declared length counts.
                if message.isComplete { messages.append(Array(message.bytes.prefix(message.length))) }
                current = message.isComplete ? nil : message
            case 3:
                continue // Flow control carries no data.
            default:
                throw .malformed
            }
        }
        if let current { throw current.error }
        return messages
    }
}
