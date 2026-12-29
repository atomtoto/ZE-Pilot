/// The languages of the apps and of the vehicle definition.
public enum AppLanguage: String, Codable, CaseIterable, Sendable {
    case en, fr
}

/// A text the definition gives in both languages.
public struct LocalizedText: Hashable, Codable, Sendable {
    public let en: String
    public let fr: String

    public init(en: String, fr: String) {
        self.en = en
        self.fr = fr
    }

    public func text(in language: AppLanguage) -> String {
        switch language {
        case .en: en
        case .fr: fr
        }
    }

    func replacing(_ placeholder: String, with value: String) -> LocalizedText {
        LocalizedText(
            en: en.replacing(placeholder, with: value),
            fr: fr.replacing(placeholder, with: value)
        )
    }
}
