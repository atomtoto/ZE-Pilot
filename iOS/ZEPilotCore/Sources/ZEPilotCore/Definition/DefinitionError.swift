import Foundation

/// Why a definition file was refused. The message names the entry at fault.
public struct DefinitionError: Error, LocalizedError, Hashable, Sendable {
    public let message: String

    public var errorDescription: String? { message }

    init(_ message: String) {
        self.message = message
    }

    init(_ error: DecodingError) {
        func describe(_ context: DecodingError.Context) -> String {
            let path = context.codingPath
                .map { key in key.intValue.map { "[\($0)]" } ?? key.stringValue }
                .joined(separator: ".")
            return path.isEmpty ? context.debugDescription : "\(path): \(context.debugDescription)"
        }
        switch error {
        case .dataCorrupted(let context), .keyNotFound(_, let context),
             .typeMismatch(_, let context), .valueNotFound(_, let context):
            message = describe(context)
        @unknown default:
            message = error.localizedDescription
        }
    }

    /// Decodes JSON and turns Foundation's errors into a message that names the place.
    static func decoding<Value: Decodable>(_ type: Value.Type, from data: Data) throws(DefinitionError) -> Value {
        do {
            return try JSONDecoder().decode(type, from: data)
        } catch let error as DecodingError {
            throw DefinitionError(error)
        } catch {
            throw DefinitionError(error.localizedDescription)
        }
    }
}
