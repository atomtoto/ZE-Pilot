import Foundation

/// The details of the CSV files (RFC 4180): the same text whatever the language of the phone.
enum CsvFormat {
    static let lineEnd = "\r\n"
    private static let dateStyle = Date.ISO8601FormatStyle(includingFractionalSeconds: true)

    static func line(_ fields: [String]) -> String {
        fields.map(escape).joined(separator: ",") + lineEnd
    }

    /// Up to 6 decimals, without useless zeros: enough for every scale of the definition, and it
    /// hides the rounding noise of binary numbers.
    static func number(_ value: Double) -> String {
        let text = String(format: "%.6f", value)
        let trimmed = text.replacing(/\.?0+$/, with: "")
        return trimmed == "-0" ? "0" : trimmed
    }

    /// UTC, with a `Z`.
    static func date(_ date: Date) -> String {
        date.formatted(dateStyle)
    }

    static func date(from text: String) -> Date? {
        try? dateStyle.parse(text)
    }

    /// The rows of a file. A last line without its end was cut by a crash: it is dropped, because
    /// its last number may be cut too.
    static func rows(of text: String) -> [[String]] {
        var rows: [[String]] = []
        var row: [String] = []
        var field = ""
        var isQuoted = false
        var characters = text.unicodeScalars.makeIterator()
        var next = characters.next()
        while let character = next {
            next = characters.next()
            switch character {
            case "\"" where isQuoted && next == "\"":
                field.unicodeScalars.append(character)
                next = characters.next()
            case "\"": isQuoted.toggle()
            case "," where !isQuoted:
                row.append(field)
                field = ""
            case "\n" where !isQuoted:
                rows.append(row + [field])
                row = []
                field = ""
            case "\r" where !isQuoted: continue
            default: field.unicodeScalars.append(character)
            }
        }
        return rows
    }

    private static func escape(_ field: String) -> String {
        guard field.contains(where: { ",\"\r\n".contains($0) }) else { return field }
        return "\"" + field.replacing("\"", with: "\"\"") + "\""
    }
}
