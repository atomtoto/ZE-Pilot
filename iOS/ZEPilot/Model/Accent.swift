import SwiftUI

/// The color of the app, chosen with the icon: the blue of its first icon, or the yellow of the postal vans.
enum Accent: String, CaseIterable {
    case blue, yellow

    /// Of texts, symbols and selections. A bright yellow cannot be read on white: it is deeper in light mode.
    var color: Color { self == .blue ? .accentColor : Color(.accentYellow) }
    /// Of bars and charts.
    var line: Color { self == .blue ? .accentColor : Color(.accentYellowLine) }
    /// Behind the text of a prominent button, and the color of that text.
    var fill: Color { self == .blue ? .accentColor : Color(.accentYellowFill) }
    var onFill: Color { self == .blue ? .white : .black }
    /// Behind the van of the Overview.
    var hero: [Color] {
        self == .blue ? [Color(.heroTop), Color(.heroBottom)] : [Color(.heroYellowTop), Color(.heroYellowBottom)]
    }
}

extension EnvironmentValues {
    @Entry var accent = Accent.blue
}

/// The native prominent button, whose text stays readable on the yellow.
struct AccentButtonStyle: PrimitiveButtonStyle {
    var isGlass = false

    func makeBody(configuration: Configuration) -> some View { ProminentButton(configuration: configuration, isGlass: isGlass) }

    private struct ProminentButton: View {
        let configuration: Configuration
        let isGlass: Bool

        @Environment(\.accent) private var accent
        @Environment(\.isEnabled) private var isEnabled

        var body: some View {
            let button = Button(role: configuration.role, action: configuration.trigger) {
                configuration.label.foregroundStyle(isEnabled ? AnyShapeStyle(accent.onFill) : AnyShapeStyle(.foreground))
            }
            .tint(accent.fill)
            if isGlass { button.buttonStyle(.glassProminent) } else { button.buttonStyle(.borderedProminent) }
        }
    }
}

extension PrimitiveButtonStyle where Self == AccentButtonStyle {
    static var accentProminent: Self { .init() }
    static var accentGlass: Self { .init(isGlass: true) }
}
