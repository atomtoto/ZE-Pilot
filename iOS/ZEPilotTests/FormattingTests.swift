import Foundation
import Testing
import ZEPilotCore
@testable import ZEPilot

struct FormattingTests {
    private let english = ValueFormatter(language: .en, locale: Locale(identifier: "en_GB"))
    private let french = ValueFormatter(language: .fr, locale: Locale(identifier: "fr_FR"))
    private let miles = ValueFormatter(
        units: UnitPreferences(distance: .miles, temperature: .fahrenheit), language: .en, locale: Locale(identifier: "en_GB")
    )

    @Test(arguments: [
        (100, "km", 0, "62\u{A0}mi"), (100, "km/h", 0, "62\u{A0}mph"), (15, "kWh/100 km", 1, "24.1\u{A0}kWh/100\u{A0}mi"),
        (20, "°C", 0, "68\u{A0}°F"), (-40, "°C", 0, "-40\u{A0}°F"), (380.5, "V", 1, "380.5\u{A0}V"),
    ])
    func convertsToTheUnitsOfTheOwner(value: Double, unit: String, decimals: Int, text: String) {
        #expect(miles.format(value, unit: unit, decimals: decimals).text == text)
    }

    @Test(arguments: [
        (48213, "km", 0, "48,213\u{A0}km", "48\u{202F}213\u{A0}km"), (71.9, "%", 1, "71.9%", "71,9\u{A0}%"),
        (3200, "rpm", 0, "3,200\u{A0}rpm", "3\u{202F}200\u{A0}tr/min"),
        (17.4, "kWh/100 km", 1, "17.4\u{A0}kWh/100\u{A0}km", "17,4\u{A0}kWh/100\u{A0}km"),
    ])
    func followsTheLanguage(value: Double, unit: String, decimals: Int, en: String, fr: String) {
        #expect(english.format(value, unit: unit, decimals: decimals).text == en)
        #expect(french.format(value, unit: unit, decimals: decimals).text == fr)
    }

    @Test(arguments: [FaultDetailKind.distance, .firstSeenAt, .lastSeenAt, .distancePresent])
    func givesTheDistancesOfAFaultTheirUnit(kind: FaultDetailKind) {
        #expect(miles.text(48213, of: kind) == "29,958\u{A0}mi")
        #expect(french.text(48213, of: kind) == "48\u{202F}213\u{A0}km")
    }

    @Test(arguments: [FaultDetailKind.occurrences, .cyclesSince])
    func countsWithoutAUnit(kind: FaultDetailKind) {
        #expect(miles.text(12, of: kind) == "12")
    }

    @Test(arguments: [(-7, "7.0\u{A0}kW"), (7, "7.0\u{A0}kW"), (0, "0.0\u{A0}kW")])
    func showsThePowerWithoutASign(power: Double, text: String) {
        #expect(PowerBar.text(power, english) == text)
    }

    @Test func neverShowsMinusZero() {
        #expect(english.number(-0.04, decimals: 1) == "0.0")
        #expect(english.number(-0.06, decimals: 1) == "-0.1")
    }

    @Test func signsTheDeviations() {
        #expect(english.number(0.004, decimals: 3, signed: true) == "+0.004")
        #expect(english.number(-0.012, decimals: 3, signed: true) == "-0.012")
        #expect(english.number(0, decimals: 3, signed: true) == "0.000")
    }

    @Test(arguments: [(125, "2\u{A0}h\u{A0}05\u{A0}min"), (59.6, "1\u{A0}h\u{A0}00\u{A0}min"), (45, "45\u{A0}min"), (0, "0\u{A0}min")])
    func writesDurations(minutes: Double, text: String) {
        #expect(english.format(minutes, unit: "min", decimals: 0).text == text)
    }

    @Test func writesTheTimeOfARecording() {
        #expect(english.clock(seconds: 65.9) == "1:05")
        #expect(english.clock(seconds: 4325) == "1:12:05")
    }

    @Test func namesStates() throws {
        let library = try VehicleLibrary.load()
        let plug = try #require(library.signal(SignalID.plug))
        let state = try #require(plug.origins.first?.signal.states.first)
        #expect(english.format(Double(state.key), of: plug).text == state.value.local)
        // A state nobody published keeps its number.
        #expect(english.format(250, of: plug).text == "250")
    }

    @Test func givesTheRangeOfAnArray() throws {
        let cell = try #require(try VehicleLibrary.load().signal("cell.12"))
        #expect(cell.elementNumber(of: "cell.12") == 12)
        #expect(english.range(3.944, 3.96, of: cell) == "3.944 – 3.960\u{A0}V")
        #expect(english.range(3.96, 3.96, of: cell) == "3.960\u{A0}V")
    }
}
