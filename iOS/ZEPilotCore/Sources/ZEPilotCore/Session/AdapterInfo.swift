/// What the adapter is and what it can do.
public struct AdapterInfo: Hashable, Sendable {
    /// The answer to `ATI`, such as `ELM327 v2.3`.
    public internal(set) var elmVersion = ""
    /// The device's own name, when it gives one.
    public internal(set) var deviceDescription: String?
    /// The STN chip and firmware, when there is one.
    public internal(set) var stn: String?
    /// Voltage of the van's 12 V network, measured by the adapter when it was set up.
    public internal(set) var voltage: Double?
    public internal(set) var refusedCommands: [String] = []
    /// False when the adapter cannot be told how to ask for the rest of a long answer.
    public internal(set) var supportsFlowControlSetup = true
    /// False when the adapter cannot listen to the frames the van sends by itself.
    public internal(set) var supportsMonitoring = true
    /// True when the adapter puts the length byte in front of each request by itself. Normally the
    /// app writes it.
    public internal(set) var addsLengthByte = false
}
