/// The link to an adapter: Bluetooth, Wi-Fi or the simulator. It only carries bytes.
public protocol AdapterTransport: Sendable {
    /// The name shown to the owner.
    var label: String { get }

    /// Connects. May be called again after `close()` or after the link was lost. Must end when its
    /// task is cancelled or when `close()` is called meanwhile, or the monitor could not stop.
    func open() async throws

    /// What the adapter sends since the last `open()`. It is read by one session only, and must
    /// finish when the link is closed or lost.
    var incoming: AsyncStream<[UInt8]> { get async }

    /// Returns once the bytes are handed over. Throws when the link is lost.
    func write(_ bytes: [UInt8]) async throws

    func close() async
}
