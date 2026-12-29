import Foundation
import SwiftUI
import Testing
import UIKit
import ZEPilotCore
@testable import ZEPilot

struct ResourceTests {
    @Test func symbolsExist() {
        let problems: [ConnectionProblem] = [
            .bluetoothOff, .bluetoothDenied, .bluetoothMissing, .localNetworkDenied, .unreachable(address: ""), .silent,
            .notAnAdapter, .unsupported(command: ""), .lost,
        ]
        let reliabilities: [Reliability] = EvidenceLevel.allCases.map(Reliability.known) + [.calculated, .unknown]
        let symbols = VehicleActivity.allCases.map(\.symbol) + SignalCategory.shown.map(\.symbol) + DemoScenario.shown.map(\.symbol)
            + problems.map(\.symbol) + reliabilities.map(\.symbol) + [CellMap.lowestSymbol, CellMap.highestSymbol]
        for symbol in symbols { #expect(UIImage(systemName: symbol) != nil, "\(symbol) does not exist") }
    }

    @Test func everyCategoryAndScenarioIsShown() {
        #expect(Set(SignalCategory.shown) == Set(SignalCategory.allCases))
        #expect(Set(DemoScenario.shown) == Set(DemoScenario.allCases))
    }

    @Test func screensNameValuesThatExist() throws {
        let library = try VehicleLibrary.load()
        let ids = KeyValuesSection.ids + BatteryView.summary + BatteryView.temperatures + BatteryView.limits + BatteryView.counters
            + SignalID.ChargeLog.all + [
                SignalID.range, SignalID.vin, SignalID.chargeMode, SignalID.plug, SignalID.chargeStatus, SignalID.mainsPower,
                SignalID.timeLeft, SignalID.pilotCurrent, SignalID.cell, SignalID.module, SignalID.power,
            ]
        for id in ids { #expect(library.signal(id) != nil, "\(id) is not in the definition") }
    }

    @Test func summaryOfTheBatteryHasItsInsulation() {
        #expect(BatteryView.summary.contains("battery.insulationResistance"))
    }

    @Test func iconsExist() {
        let alternates = (Bundle.main.object(forInfoDictionaryKey: "CFBundleIcons") as? [String: Any])?["CFBundleAlternateIcons"]
        let names = (alternates as? [String: Any]).map { Set($0.keys) } ?? []
        #expect(AppIcon.all.count == 12)
        for icon in AppIcon.all {
            #expect(UIImage(named: icon.previewName) != nil, "\(icon.previewName) is missing")
            if let name = icon.alternateName { #expect(names.contains(name), "\(name) is not an icon of the app") }
        }
    }

    /// Every text has its French version, with the no-break space of French before double punctuation.
    @Test func everyTextIsTranslated() throws {
        func table(_ language: String) throws -> [String: String] {
            let url = try #require(Bundle.main.url(
                forResource: "Localizable", withExtension: "strings", subdirectory: nil, localization: language
            ))
            return try #require(NSDictionary(contentsOf: url) as? [String: String])
        }
        let french = try table("fr"), english = try table("en")
        #expect(french.count > 300)
        #expect(Set(french.keys) == Set(english.keys))
        for (key, text) in french {
            #expect(text.firstMatch(of: /[^\u{A0}\u{202F}][;?!]|[ \w]:(\s|$)/) == nil, "\(key): \(text)")
            #expect(!text.contains("'"), "\(key): \(text)")
        }
    }
}
