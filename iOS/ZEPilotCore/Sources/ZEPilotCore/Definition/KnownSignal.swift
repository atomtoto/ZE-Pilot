/// The values the engine itself works with, by their id in the definition. Where they are and how
/// they are scaled stays in the definition.
enum KnownSignal {
    static let speed = "vehicle.speed"
    static let key = "vehicle.key"
    static let odometer = "vehicle.odometer"
    static let soc = "battery.soc"
    static let voltage = "battery.voltage"
    static let current = "battery.current"
    static let batteryTemperature = "battery.temperature"
    static let cell = "cell"
    static let chargeMode = "charge.mode"
    static let chargeStatus = "charge.status"
    static let mainsPower = "charge.mainsPower"
    static let torque = "motor.torque"
    static let statorTemperature = "motor.statorTemperature"
    static let batteryComputerSoc = "lbc.soc"
}
