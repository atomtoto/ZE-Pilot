import Foundation
import Testing
@testable import ZEPilotCore

/// The files both apps share. They are read where they are: a copy could go stale.
enum ProtocolFiles {
    private static let root = URL(filePath: #filePath)
        .appending(path: "../../../../../../Protocol").standardizedFileURL

    static func data(_ path: String) throws -> Data {
        try Data(contentsOf: root.appending(path: path))
    }

    static let definitionData = try! data("data/kangoo-ze.json")
    static let definition = try! VehicleDefinition.decode(definitionData)
    static let adapters = try! AdapterCatalog.decode(data("data/adapters.json"))

    /// The cases of a vector file.
    static func cases<Case: Decodable>(_ name: String, as type: Case.Type = Case.self) -> [Case] {
        try! JSONDecoder().decode(VectorFile<Case>.self, from: data("test-vectors/\(name).json")).cases
    }

    private struct VectorFile<Case: Decodable>: Decodable {
        let cases: [Case]
    }
}

extension VehicleDefinition {
    static var kangoo: VehicleDefinition { ProtocolFiles.definition }

    /// The definition with parts of its text replaced, for a van that differs from what the app expects.
    static func kangoo(replacing changes: [String: String]) throws -> VehicleDefinition {
        var text = String(decoding: ProtocolFiles.definitionData, as: UTF8.self)
        for (old, new) in changes {
            try #require(text.contains(old))
            text = text.replacing(old, with: new)
        }
        return try VehicleDefinition.decode(Data(text.utf8))
    }

    subscript(ecu id: String) -> EcuDefinition { ecu(id)! }
}

func bytes(_ hex: String) -> [UInt8] { Hex.bytes(hex)! }
