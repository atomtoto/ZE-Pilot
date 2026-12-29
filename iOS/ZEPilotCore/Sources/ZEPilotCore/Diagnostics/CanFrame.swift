/// A frame seen on the van's network.
public struct CanFrame: Hashable, Sendable {
    public let id: UInt32
    public let data: [UInt8]

    public init(id: UInt32, data: [UInt8]) {
        self.id = id
        self.data = data
    }
}
