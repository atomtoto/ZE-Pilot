import Foundation
import ZEPilotCore

enum DistanceUnit: String, CaseIterable { case kilometres, miles }
enum TemperatureUnit: String, CaseIterable { case celsius, fahrenheit }

/// What the owner chose, kept between launches.
@Observable final class AppSettings {
    private enum Key {
        static let variant = "variant"
        static let connectsAutomatically = "connectsAutomatically"
        static let refreshRate = "refreshRate"
        static let distance = "distanceUnit"
        static let temperature = "temperatureUnit"
        static let keepsScreenOn = "keepsScreenOn"
        static let accent = "accent"
        static let hasSeenWelcome = "hasSeenWelcome"
        static let lastAdapter = "lastAdapter"
        static let customHost = "customHost"
        static let customPort = "customPort"
    }

    static let defaultPort = 35000

    @ObservationIgnored private let defaults: UserDefaults

    var variant: VehicleVariant { didSet { defaults.set(variant.rawValue, forKey: Key.variant) } }
    var connectsAutomatically: Bool { didSet { defaults.set(connectsAutomatically, forKey: Key.connectsAutomatically) } }
    var refreshRate: RefreshRate { didSet { defaults.set(refreshRate.rawValue, forKey: Key.refreshRate) } }
    var distance: DistanceUnit { didSet { defaults.set(distance.rawValue, forKey: Key.distance) } }
    var temperature: TemperatureUnit { didSet { defaults.set(temperature.rawValue, forKey: Key.temperature) } }
    var keepsScreenOn: Bool { didSet { defaults.set(keepsScreenOn, forKey: Key.keepsScreenOn) } }
    var accent: Accent { didSet { defaults.set(accent.rawValue, forKey: Key.accent) } }
    var hasSeenWelcome: Bool { didSet { defaults.set(hasSeenWelcome, forKey: Key.hasSeenWelcome) } }
    /// The last real adapter that worked. The demo is never remembered here.
    var lastAdapter: AdapterChoice? {
        didSet { defaults.set(lastAdapter.flatMap { try? JSONEncoder().encode($0) }, forKey: Key.lastAdapter) }
    }
    var customHost: String { didSet { defaults.set(customHost, forKey: Key.customHost) } }
    var customPort: Int { didSet { defaults.set(customPort, forKey: Key.customPort) } }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        variant = defaults.string(forKey: Key.variant).flatMap { .init(rawValue: $0) } ?? .ze33
        connectsAutomatically = defaults.object(forKey: Key.connectsAutomatically) as? Bool ?? true
        refreshRate = defaults.string(forKey: Key.refreshRate).flatMap { .init(rawValue: $0) } ?? .normal
        distance = defaults.string(forKey: Key.distance).flatMap { .init(rawValue: $0) } ?? .kilometres
        temperature = defaults.string(forKey: Key.temperature).flatMap { .init(rawValue: $0) } ?? .celsius
        keepsScreenOn = defaults.object(forKey: Key.keepsScreenOn) as? Bool ?? true
        accent = defaults.string(forKey: Key.accent).flatMap { .init(rawValue: $0) } ?? .blue
        hasSeenWelcome = defaults.bool(forKey: Key.hasSeenWelcome)
        lastAdapter = defaults.data(forKey: Key.lastAdapter).flatMap { try? JSONDecoder().decode(AdapterChoice.self, from: $0) }
        customHost = defaults.string(forKey: Key.customHost) ?? ""
        customPort = defaults.object(forKey: Key.customPort) as? Int ?? Self.defaultPort
    }
}
