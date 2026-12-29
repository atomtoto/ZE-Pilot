/// Remembers which requests are answered by a single frame.
///
/// Told to expect one frame, the adapter answers at once instead of waiting for more. A wrong
/// number would cut the answer, so it is only used after the request was answered that way.
struct QuickReplies {
    private struct Key: Hashable {
        let ecuId: String
        let bytes: [UInt8]
    }

    private var isRefused = false
    private var answeredByOneFrame: Set<Key> = []
    private var dropped: Set<Key> = []

    func applies(to request: VehicleRequest, on ecu: EcuDefinition) -> Bool {
        let key = Key(ecuId: ecu.id, bytes: request.bytes)
        return !isRefused && answeredByOneFrame.contains(key) && !dropped.contains(key)
    }

    mutating func learn(_ request: VehicleRequest, on ecu: EcuDefinition) {
        answeredByOneFrame.insert(Key(ecuId: ecu.id, bytes: request.bytes))
    }

    /// This request did not work that way: do not try again on this connection.
    mutating func drop(_ request: VehicleRequest, on ecu: EcuDefinition) {
        dropped.insert(Key(ecuId: ecu.id, bytes: request.bytes))
    }

    /// The adapter does not understand the extra digit at all.
    mutating func refuse() {
        isRefused = true
    }
}
