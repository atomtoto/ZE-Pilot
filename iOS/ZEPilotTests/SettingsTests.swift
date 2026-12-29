import Foundation
import Testing
import ZEPilotCore
@testable import ZEPilot

struct SettingsTests {
    @Test func startsWithSensibleChoices() {
        let settings = AppSettings.empty()
        #expect(settings.variant == .ze33)
        #expect(settings.connectsAutomatically)
        #expect(settings.refreshRate == .normal)
        #expect(settings.distance == .kilometres)
        #expect(settings.temperature == .celsius)
        #expect(settings.keepsScreenOn)
        #expect(settings.accent == .blue)
        #expect(!settings.hasSeenWelcome)
        #expect(settings.lastAdapter == nil)
        #expect(settings.customPort == 35000)
    }

    @Test(arguments: [
        AdapterChoice.bluetooth(id: UUID(), name: "IOS-Vlink"), .wifi(host: "192.168.0.10", port: 35000),
    ])
    func keepsEverything(adapter: AdapterChoice) {
        let defaults = UserDefaults.empty()
        let settings = AppSettings(defaults: defaults)
        settings.variant = .ze22
        settings.connectsAutomatically = false
        settings.refreshRate = .slow
        settings.distance = .miles
        settings.temperature = .fahrenheit
        settings.keepsScreenOn = false
        settings.accent = .yellow
        settings.hasSeenWelcome = true
        settings.lastAdapter = adapter
        settings.customHost = "10.0.0.2"
        settings.customPort = 23

        let again = AppSettings(defaults: defaults)
        #expect(again.variant == .ze22)
        #expect(!again.connectsAutomatically)
        #expect(again.refreshRate == .slow)
        #expect(again.distance == .miles)
        #expect(again.temperature == .fahrenheit)
        #expect(!again.keepsScreenOn)
        #expect(again.accent == .yellow)
        #expect(again.hasSeenWelcome)
        #expect(again.lastAdapter == adapter)
        #expect(again.customHost == "10.0.0.2")
        #expect(again.customPort == 23)
    }

    @Test func forgetsTheLastAdapter() {
        let defaults = UserDefaults.empty()
        let settings = AppSettings(defaults: defaults)
        settings.lastAdapter = .wifi(host: "192.168.0.10", port: 35000)
        settings.lastAdapter = nil
        #expect(AppSettings(defaults: defaults).lastAdapter == nil)
    }
}
