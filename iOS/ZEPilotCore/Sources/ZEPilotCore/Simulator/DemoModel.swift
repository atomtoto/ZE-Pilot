import Foundation

public enum DemoScenario: String, Codable, CaseIterable, Sendable {
    case parked, driving, charging, asleep
}

/// The state of the demo van at one moment. Every value is a pure function of the scenario, the
/// version of the van and the time: the two apps show the same demo.
struct DemoModel {
    let variant: VehicleVariant
    let scenario: DemoScenario
    /// Seconds since the scenario started.
    let time: Double
    /// kWh.
    let usableEnergy: Double

    // MARK: Driving

    private static let slowWave = (amplitude: 26.0, pulsation: 2 * Double.pi / 67)
    private static let fastWave = (amplitude: 7.0, pulsation: 2 * Double.pi / 19)
    private static let meanSpeed = 48.0

    /// km/h.
    var speed: Double {
        guard scenario == .driving else { return 0 }
        let (slow, fast) = (Self.slowWave, Self.fastWave)
        return max(0, Self.meanSpeed + slow.amplitude * sin(slow.pulsation * time) + fast.amplitude * sin(fast.pulsation * time))
    }

    /// km/h per second.
    private var acceleration: Double {
        guard speed > 0 else { return 0 }
        let (slow, fast) = (Self.slowWave, Self.fastWave)
        return slow.amplitude * slow.pulsation * cos(slow.pulsation * time)
            + fast.amplitude * fast.pulsation * cos(fast.pulsation * time)
    }

    /// Kilometres since the scenario started. The speed never reaches zero, so its integral is exact.
    var distance: Double {
        guard scenario == .driving else { return 0 }
        let (slow, fast) = (Self.slowWave, Self.fastWave)
        return (Self.meanSpeed * time
            + slow.amplitude / slow.pulsation * (1 - cos(slow.pulsation * time))
            + fast.amplitude / fast.pulsation * (1 - cos(fast.pulsation * time))) / 3600
    }

    // MARK: Energy

    /// kW taken from the battery, negative when it is being filled.
    var power: Double {
        switch scenario {
        case .driving:
            min(44, max(-25, 0.9 + 0.09 * speed + 0.0006 * speed * speed + 0.55 * acceleration * speed / 10))
        case .charging: isFull ? 0 : -Self.chargerEfficiency * mainsPower
        case .parked, .asleep: 0.35
        }
    }

    private static let startSoc = (driving: 72.0, charging: 46.0)

    /// %.
    var soc: Double {
        switch scenario {
        case .driving: max(0, Self.startSoc.driving - time / 75)
        // Faster than a real charge, so that the demo moves.
        case .charging: min(100, Self.startSoc.charging + time / 18)
        case .parked, .asleep: Self.startSoc.driving
        }
    }

    /// kWh taken from the battery since the scenario started.
    private var energyUsed: Double {
        scenario == .driving ? usableEnergy * (Self.startSoc.driving - soc) / 100 : 0
    }

    private static let chargerEfficiency = 0.92

    private var isPlugged: Bool { scenario == .charging }
    private var isFull: Bool { soc >= 100 }
    private var isCharging: Bool { isPlugged && !isFull }

    /// kW taken from the grid. A full battery takes nothing more, even with the cable still in.
    var mainsPower: Double {
        guard isCharging else { return 0 }
        return variant == .ze33 ? 7.2 : 3.5
    }

    var voltage: Double { 346 + 0.5 * soc - 0.12 * power }

    /// A, positive while charging.
    var current: Double { -power * 1000 / voltage }

    func cellVoltage(_ number: Int) -> Double {
        voltage / 96 + 0.004 * sin(Double(number) * 1.7) - (number == 37 ? 0.012 : 0)
    }

    /// °C.
    var packTemperature: Double {
        switch scenario {
        case .driving, .charging: 19 + min(8, time / 300)
        case .parked, .asleep: 19
        }
    }

    /// Nil for the empty positions of the 33 kWh pack.
    func moduleTemperature(_ number: Int) -> Double? {
        if variant == .ze33, number > 17 || number.isMultiple(of: 3) { return nil }
        return packTemperature + Double(number % 3) - 1
    }

    private var modules: [Double] { (1...24).compactMap(moduleTemperature) }
    private var cells: [Double] { (1...96).map(cellVoltage) }

    private var chargeStatus: Double {
        guard isPlugged else { return 0 }
        return isFull ? 2 : 3
    }

    /// Minutes, or nil when not charging.
    private var timeLeft: Double? {
        guard isCharging else { return nil }
        return ((100 - soc) / 100 * usableEnergy / (Self.chargerEfficiency * mainsPower) * 60).rounded(.up)
    }

    /// Volts on the 12 V network: held up by the converter while the van is awake.
    var lowVoltage: Double { scenario == .asleep ? 12.6 : 14.2 }

    // MARK: Signals

    static let vin = "VF1DEMO0000000000"

    /// The value of a signal, or nil when the demo van has none for it.
    /// - Parameter element: number of the element of an array, such as the cell.
    func value(of signalId: String, element: Int) -> Double? {
        drivingValue(signalId) ?? batteryValue(signalId, element: element) ?? chargingValue(signalId)
            ?? comfortValue(signalId) ?? chargeLogValue(signalId, element: element)
    }

    private var odometer: Double { 48213 + distance }
    private var range: Double { soc * (variant == .ze33 ? 2.1 : 1.2) }

    /// °C. The motor and its electronics are warm after a drive only.
    private func motorTemperature(_ whileDriving: Double) -> Double {
        scenario == .driving ? whileDriving : whileDriving - 15
    }

    private func drivingValue(_ signalId: String) -> Double? {
        let isDriving = scenario == .driving
        return switch signalId {
        case "vehicle.speed": speed
        case "vehicle.key": isPlugged ? 0 : 1
        case "vehicle.gear": isDriving ? 4 : 1
        case "vehicle.accelerator": isDriving ? max(0, power) / 44 * 100 : 0
        case "vehicle.brake": 1
        case "vehicle.parkingBrake": isDriving ? 0 : 1
        case "vehicle.ecoMode", "vehicle.cruise": 0
        case "vehicle.startRefusal": isPlugged ? 1 : 0
        case "vehicle.range": range
        case "vehicle.rangeEco": range * 1.15
        case "vehicle.rangeMin": range * 0.8
        case "vehicle.meanConsumption": 17.8
        case "vehicle.odometer", "evc.odometer": odometer
        case "trip.distance": 36 + distance
        case "trip.energy": 6.4 + energyUsed
        case "trip.meanConsumption": 17.4
        case "trip.recovered": 1.3
        case "trip.accessories": 0.9
        case "motor.speed": speed * 72
        case "motor.torque": isDriving ? power * (power > 0 ? 4.2 : 4.5) : 0
        case "motor.inverterTemperature": motorTemperature(34)
        case "motor.converterCoolant": motorTemperature(31)
        case "motor.powerStageTemperature": motorTemperature(38)
        case "motor.statorTemperature": motorTemperature(47)
        case "motor.excitationTemperature", "motor.rotorTemperature": motorTemperature(52)
        default: nil
        }
    }

    private func batteryValue(_ signalId: String, element: Int) -> Double? {
        switch signalId {
        case "battery.soc", "lbc.soc", "lbc.rawSoc", "vehicle.dashboardSoc": soc
        case "battery.soh", "lbc.soh": 91
        case "lbc.sohMin": 90
        case "battery.voltage", "lbc.packVoltage", "lbc.cellSum": voltage
        case "battery.current", "lbc.current": current
        case "battery.energy": usableEnergy * soc / 100
        case "battery.temperature": packTemperature
        case "battery.temperatureMax", "lbc.temperatureMax": packTemperature + 1
        case "battery.dischargeLimit", "lbc.outputLimit": 44
        case "battery.chargeLimit", "lbc.inputLimit": 38
        case "battery.consumedTotal": 8450
        case "battery.insulation", "balancing": 0
        case "battery.insulationResistance", "lbc.isolation": 1200
        case "battery.contactors", "lbc.interlock": 2
        case "lbc.relays": 1
        case "lbc.temperatureMin": modules.min()
        case "lbc.temperatureMean": modules.reduce(0, +) / Double(modules.count)
        case "module": moduleTemperature(element)
        case "cell": cellVoltage(element)
        case "lbc.cellMin": cells.min()
        case "lbc.cellMax": cells.max()
        case "lbc.resistance": 95
        case "lbc.capacity": 0.91 * (variant == .ze33 ? 118 : 65)
        case "lbc.quickCharges": 0
        case "lbc.normalCharges": 640
        case "lbc.fullCharges": 210
        case "lbc.partialCharges": 430
        case "lbc.distance": odometer - 5
        case "lbc.energyTotal": 9120
        default: nil
        }
    }

    private func chargingValue(_ signalId: String) -> Double? {
        let gridVoltage = isPlugged ? 230.0 : 0
        let outputPower = Self.chargerEfficiency * mainsPower
        return switch signalId {
        case "charge.mode": isCharging ? 1 : 0
        case "charge.plug": isPlugged ? 2 : 0
        case "charge.supply": isPlugged ? 1 : 0
        case "charge.finished": isPlugged && isFull ? 1 : 0
        case "charge.status": chargeStatus
        case "charge.timeLeft": timeLeft
        case "charge.mainsPower", "chargeControl.mainsPower": mainsPower
        case "charge.batteryLimit", "lbc.chargeLimit": variant == .ze33 ? 7.4 : 3.7
        case "charge.pilotCurrent": isPlugged ? (variant == .ze33 ? 32 : 16) : 0
        case "charger.mainsVoltage": gridVoltage
        case "charger.mainsCurrent": mainsPower * 1000 / 230
        case "charger.frequency": isPlugged ? 50 : 0
        case "charger.outputPower": outputPower
        case "charger.outputVoltage": isCharging ? voltage : 0
        case "charger.outputCurrent": outputPower * 1000 / voltage
        case "charger.coolantIn": 28
        case "charger.coolantOut": 31
        case "charger.state": isCharging ? 85 : 1
        case "chargeControl.availableCurrent": isPlugged ? 32 : 0
        case "chargeControl.lock": isPlugged ? 1 : 0
        default: nil
        }
    }

    /// Climate, 12 V network, doors and service.
    private func comfortValue(_ signalId: String) -> Double? {
        switch signalId {
        case "climate.outside": 14
        case "climate.heaterWater": 24
        case "climate.heaterPower", "climate.compressorPower", "climate.compressorSpeed", "climate.preheating": 0
        case "climate.refrigerantPressure": 6.5
        case "climate.blower": 20
        case "lowVoltage.battery", "lbc.lowVoltage": lowVoltage
        case "lowVoltage.batteryCurrent": 3
        case "lowVoltage.converterState": 2
        case "lowVoltage.converterVoltage": 14.2
        case "lowVoltage.converterCurrent": 22
        case "lowVoltage.converterLoad": 14
        case "door.frontLeft", "door.frontRight", "door.rearLeft", "door.rearRight", "door.back": 0
        case "service.distance": 11800
        case "service.months": 7
        default: nil
        }
    }

    private func chargeLogValue(_ signalId: String, element: Int) -> Double? {
        switch signalId {
        case "chargeLog.odometer": Self.chargeLog[element - 1].odometer
        case "chargeLog.end": Self.chargeLog[element - 1].end
        case "chargeLog.type": Self.chargeLog[element - 1].type
        case "chargeLog.soc": Self.chargeLog[element - 1].soc
        case "chargeLog.temperature": Self.chargeLog[element - 1].temperature
        case "chargeLog.duration": Self.chargeLog[element - 1].duration
        default: nil
        }
    }

    /// The last ten charges, oldest first.
    private static let chargeLog: [(odometer: Double, end: Double, type: Double, soc: Double, temperature: Double, duration: Double)] = [
        (46817, 0, 0, 100, 14, 214), (46962, 0, 0, 100, 13, 187), (47098, 1, 0, 84, 15, 96),
        (47241, 0, 4, 100, 12, 243), (47389, 0, 0, 100, 12, 205), (47530, 1, 0, 91.4, 16, 128),
        (47684, 0, 0, 100, 17, 226), (47839, 0, 4, 100, 15, 231), (47991, 0, 0, 100, 18, 209),
        (48127, 0, 0, 100, 19, 178),
    ]
}
