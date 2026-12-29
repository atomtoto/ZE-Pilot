import SwiftUI
import Testing
@testable import ZEPilot

@MainActor struct AccentTests {
    private static func luminance(_ color: Color, _ style: UIUserInterfaceStyle) -> Double {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0
        UIColor(color).resolvedColor(with: .init(userInterfaceStyle: style)).getRed(&red, green: &green, blue: &blue, alpha: nil)
        let linear = [red, green, blue].map { $0 <= 0.04045 ? $0 / 12.92 : pow(($0 + 0.055) / 1.055, 2.4) }
        return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
    }

    private static func contrast(_ one: Color, _ other: Color, _ style: UIUserInterfaceStyle) -> Double {
        let values = [luminance(one, style), luminance(other, style)].sorted()
        return (values[1] + 0.05) / (values[0] + 0.05)
    }

    @Test(arguments: Accent.allCases, [UIUserInterfaceStyle.light, .dark])
    func staysReadable(accent: Accent, style: UIUserInterfaceStyle) {
        for background in [UIColor.systemGroupedBackground, .secondarySystemGroupedBackground] {
            #expect(Self.contrast(accent.color, Color(background), style) >= 4.5)
        }
        #expect(Self.contrast(accent.line, Color(.secondarySystemGroupedBackground), style) >= 3)
        #expect(Self.contrast(accent.onFill, accent.fill, style) >= (accent == .yellow ? 4.5 : 3))
    }
}
