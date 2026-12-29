import Foundation
import Testing
@testable import ZEPilotCore

@Suite struct AdapterCatalogTests {
    let catalog = ProtocolFiles.adapters

    @Test(arguments: [
        ("IOS-Vlink", "Vgate iCar Pro"), ("vLinker MC-IOS", "Vgate vLinker"), ("OBDLink CX", "OBDLink"),
        ("WiC_0123456789ab", "WiCAN"), ("Headphones", nil), ("", nil),
    ])
    func recognisesAName(_ name: String, _ brand: String?) {
        #expect(catalog.names.match(name) == brand)
    }

    @Test func hasWifiAddresses() {
        #expect(catalog.wifi.first?.host == "192.168.0.10")
        #expect(catalog.wifi.first?.port == 35000)
        #expect(catalog.wifi.first { $0.id == "wican" }?.note != nil)
    }

    @Test(arguments: ["18f0", "000018F0", "000018f0-0000-1000-8000-00805f9b34fb"])
    func treatsShortAndLongFormsAsEqual(_ text: String) {
        #expect(BluetoothUUID(text) == BluetoothUUID("18F0"))
        #expect(BluetoothUUID(text)?.description == "18F0")
    }

    @Test(arguments: ["", "18", "18FG", "000018F0-0000-1000-8000", "not a uuid"])
    func refusesOtherText(_ text: String) {
        #expect(BluetoothUUID(text) == nil)
    }

    @Test(arguments: [
        ("\"schema\": 1", "\"schema\": 3", "schema 3"),
        ("\"port\": 35000", "\"port\": 0", "port 0"),
        ("\"service\": \"18F0\"", "\"service\": \"18\"", "18"),
        ("\"sources\": [\"wicanble\"]", "\"sources\": [\"nobody\"]", "unknown source nobody"),
    ])
    func refusesAWrongCatalog(_ old: String, _ new: String, _ message: String) throws {
        var text = String(decoding: try ProtocolFiles.data("data/adapters.json"), as: UTF8.self)
        text.replaceSubrange(try #require(text.range(of: old)), with: new)
        let error = #expect(throws: DefinitionError.self) { try AdapterCatalog.decode(Data(text.utf8)) }
        #expect(error?.message.contains(message) == true, "\(error?.message ?? "")")
    }
}
