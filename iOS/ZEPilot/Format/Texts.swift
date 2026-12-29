import Foundation
import ZEPilotCore

extension AppLanguage {
    /// The language iOS chose for the app, among those it has.
    nonisolated static let current = Bundle.main.preferredLocalizations.first?.hasPrefix("fr") == true ? AppLanguage.fr : .en
}

extension LocalizedText {
    /// In the language of the app.
    nonisolated var local: String { text(in: .current) }
}

extension NegativeCode {
    /// The number and its name in ISO 14229, which has no translation.
    nonisolated var label: String {
        ["0x" + Hex.string([value]), name].compactMap(\.self).joined(separator: " ")
    }
}

extension Error {
    /// What to say when an exchange with the van or the adapter failed.
    var exchangeMessage: LocalizedStringResource {
        switch self as any Error {
        case SessionError.vehicleAsleep: "The van is asleep"
        case SessionError.disconnected: "Not connected"
        case SessionError.brokenReply: "Answer not understood"
        case is CancellationError: "Paused in the background"
        default: "No answer"
        }
    }
}

extension ConsoleRefusal {
    var message: LocalizedStringResource {
        switch self {
        case .empty: "Type a request first."
        case .notHex: "Use pairs of digits 0–9 and letters A–F, or an AT command."
        case .tooLong: "A request holds at most 7 bytes."
        case .writesToTheVan: "Refused: only read requests starting with 17, 19, 21 or 22 are sent."
        case .changesTheAdapter: "Refused: this would change the adapter’s settings during the connection."
        }
    }
}

extension ValueAbsence {
    var message: LocalizedStringResource {
        switch self {
        case .notConnected: "Not connected"
        case .notRead: "Not read yet"
        case .old: "No recent answer"
        case .invalid: "Not available now"
        case .unsupported: "Not provided by this van"
        }
    }
}

extension VehicleActivity {
    var name: LocalizedStringResource {
        switch self {
        case .driving: "Driving"
        case .ready: "Ready to drive"
        case .parked: "Parked"
        case .charging: "Charging"
        case .unknown: "Waiting for data"
        }
    }

    var symbol: String {
        switch self {
        case .driving: "steeringwheel"
        case .ready: "key.fill"
        case .parked: "parkingsign"
        case .charging: "bolt.fill"
        case .unknown: "ellipsis"
        }
    }
}

extension SignalCategory {
    /// The order of the screens: what changes first, what identifies last.
    static let shown: [SignalCategory] = [.driving, .charging, .motor, .climate, .lowVoltage, .body, .battery, .history, .identity]

    var name: LocalizedStringResource {
        switch self {
        case .battery: "Battery"
        case .charging: "Charging and charger"
        case .driving: "Driving and trip"
        case .motor: "Motor"
        case .climate: "Climate"
        case .lowVoltage: "12\u{A0}V network"
        case .body: "Doors and service"
        case .history: "Charge history"
        case .identity: "Identity"
        }
    }

    var symbol: String {
        switch self {
        case .battery: "batteryblock"
        case .charging: "ev.plug.ac.type.2"
        case .driving: "steeringwheel"
        case .motor: "engine.combustion"
        case .climate: "thermometer.medium"
        case .lowVoltage: "minus.plus.batteryblock"
        case .body: "door.left.hand.open"
        case .history: "clock.arrow.circlepath"
        case .identity: "person.text.rectangle"
        }
    }
}

extension Reliability {
    func title(vanName: String) -> LocalizedStringResource {
        switch self {
        case .known(.confirmed): "Checked on a \(vanName)"
        case .known(.seen): "Seen on a \(vanName)"
        case .known(.published): "Not checked on a van yet"
        case .calculated: "Calculated by ZE Pilot"
        case .unknown: "Unknown for the \(vanName)"
        }
    }

    var help: LocalizedStringResource? {
        switch self {
        case .known(.confirmed): "Compared with the dashboard or another measurement."
        case .known(.seen): "A van or its battery answered with a plausible value."
        case .known(.published): "Known from the published layout of the computer only."
        case .calculated, .unknown: nil
        }
    }

    var symbol: String {
        switch self {
        case .known(.confirmed): "checkmark.seal"
        case .known(.seen): "eye"
        case .known(.published): "doc.text"
        case .calculated: "function"
        case .unknown: "questionmark.circle"
        }
    }
}

extension ConnectionStep {
    var name: LocalizedStringResource {
        switch self {
        case .opening: "Opening the connection…"
        case .identifyingAdapter: "Identifying the adapter…"
        case .lookingForVan: "Looking for the van…"
        }
    }

    static let all: [ConnectionStep] = [.opening, .identifyingAdapter, .lookingForVan]
}

extension VehicleConnection {
    var statusText: LocalizedStringResource {
        if isPaused, hasSession { return "Paused in the background" }
        return switch state {
        case .disconnected: "Not connected"
        case .connecting: "Connecting…"
        case .connected: "Connected"
        case .vehicleAsleep: "Van asleep"
        case .reconnecting(let attempt): "Reconnecting, attempt \(attempt)"
        case .failed: "Connection failed"
        }
    }

    var statusSymbol: String {
        switch state {
        case .disconnected: "powerplug"
        case .connecting, .reconnecting: "arrow.triangle.2.circlepath"
        case .connected: "powerplug.fill"
        case .vehicleAsleep: "moon.zzz"
        case .failed: "exclamationmark.triangle"
        }
    }
}

extension AdapterChoice {
    var name: String {
        switch self {
        case .bluetooth(_, let name): name
        case .wifi(let host, let port): AdapterAddress.text(host: host, port: port)
        case .demo: String(localized: "Demo")
        }
    }

    var symbol: String {
        switch self {
        case .bluetooth: "antenna.radiowaves.left.and.right"
        case .wifi: "wifi"
        case .demo: "play.circle"
        }
    }

    var linkName: LocalizedStringResource {
        switch self {
        case .bluetooth: "Bluetooth"
        case .wifi: "Wi-Fi"
        case .demo: "Demo"
        }
    }
}

extension DemoScenario {
    /// The order of the list: the liveliest first.
    static let shown: [DemoScenario] = [.driving, .charging, .parked, .asleep]

    var name: LocalizedStringResource {
        switch self {
        case .driving: "Driving"
        case .charging: "Charging"
        case .parked: "Parked"
        case .asleep: "Asleep"
        }
    }

    var symbol: String {
        switch self {
        case .driving: "steeringwheel"
        case .charging: "bolt.fill"
        case .parked: "parkingsign"
        case .asleep: "moon.zzz"
        }
    }
}

extension ConnectionProblem {
    var title: LocalizedStringResource {
        switch self {
        case .bluetoothOff: "Bluetooth is off"
        case .bluetoothDenied: "ZE Pilot cannot use Bluetooth"
        case .bluetoothMissing: "This device has no Bluetooth Low Energy"
        case .localNetworkDenied: "ZE Pilot cannot use the local network"
        case .unreachable(let address): "Cannot reach \(address)"
        case .silent: "The adapter does not answer"
        case .notAnAdapter: "This device is not an OBD2 adapter"
        case .unsupported: "This adapter cannot talk to the van"
        case .lost: "The connection was lost"
        }
    }

    var help: LocalizedStringResource {
        switch self {
        case .bluetoothOff: "Turn on Bluetooth to find your adapter."
        case .bluetoothDenied: "Allow Bluetooth for ZE Pilot in the phone’s settings."
        case .bluetoothMissing: "Use a Wi-Fi adapter instead."
        case .localNetworkDenied: "Allow the local network for ZE Pilot in the phone’s settings."
        case .unreachable: "Join the adapter’s Wi-Fi network, then try again."
        case .silent: "Unplug it, plug it back in, and make sure no other app is connected to it."
        case .notAnAdapter: "Choose another device in the list."
        case .unsupported(let command): "It refused the command \(command), which the van needs. This is common with poor ELM327 copies."
        case .lost: "Stay near the van and check that the adapter is still plugged in."
        }
    }

    var symbol: String {
        switch self {
        case .bluetoothOff, .bluetoothDenied, .bluetoothMissing: "antenna.radiowaves.left.and.right.slash"
        case .localNetworkDenied, .unreachable: "wifi.slash"
        case .silent, .lost: "powerplug"
        case .notAnAdapter, .unsupported: "xmark.circle"
        }
    }
}

extension EcuScanResult {
    /// What to say when there is no fault to show.
    var message: LocalizedStringResource {
        switch self {
        case .faults(let faults): "\(faults.count) faults"
        case .none: "No fault"
        case .noAnswer: "No answer"
        case .refused(let code): "Refused to answer: \(code.label)"
        case .unreadable: "Answer not understood"
        }
    }
}

extension FaultDetailKind {
    var name: LocalizedStringResource {
        switch self {
        case .distance: "Recorded at"
        case .cyclesSince: "Cycles since"
        case .occurrences: "Occurrences"
        case .lastSeenAt: "Last seen at"
        case .distancePresent: "Distance with this fault"
        case .firstSeenAt: "First seen at"
        }
    }
}

extension FaultStatusBit {
    var name: LocalizedStringResource {
        switch self {
        case .testFailed: "Test failing now"
        case .testFailedThisCycle: "Failed in this cycle"
        case .pending: "Waiting for confirmation"
        case .confirmed: "Confirmed"
        case .notCompletedSinceClear: "Not tested since the last clearing"
        case .failedSinceClear: "Failed since the last clearing"
        case .notCompletedThisCycle: "Not tested in this cycle"
        case .warningIndicator: "Warning light requested"
        }
    }
}
