import SwiftUI
import ZEPilotCore

/// The power of the battery around zero: put back to the left, used to the right.
struct PowerBar: View {
    /// kW, positive while the van uses energy. Nil when it is not known.
    let power: Double?

    private static let scale = -30.0...50.0

    @Environment(\.valueFormatter) private var formatter
    @Environment(\.accent) private var accent
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static func fraction(_ power: Double) -> Double {
        (power - scale.lowerBound) / (scale.upperBound - scale.lowerBound)
    }

    private var isRecovering: Bool { (power ?? 0) < -0.05 }
    private var isUsing: Bool { (power ?? 0) > 0.05 }

    var body: some View {
        VStack(spacing: 10) {
            Text(power.map { Self.text($0, formatter) } ?? ValueFormatter.nothing)
                .font(.system(.title, design: .rounded).bold())
                .monospacedDigit()
                .contentTransition(.numericText())
            bar
            ViewThatFits(in: .horizontal) {
                HStack {
                    legend
                }
                VStack(alignment: .leading, spacing: 4) {
                    legend
                }
            }
            .labelStyle(.compact)
        }
        .padding(.vertical, 4)
        .animation(reduceMotion ? nil : .smooth, value: power)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Power")
        .accessibilityValue(spokenValue)
    }

    private var bar: some View {
        Capsule()
            .fill(.fill)
            .overlay {
                BarSegment(start: Self.fraction(0), end: Self.fraction(power ?? 0))
                    .fill(isRecovering ? .green : accent.line)
            }
            .overlay {
                // The zero, always visible.
                GeometryReader { geometry in
                    Capsule()
                        .fill(.primary)
                        .frame(width: 3, height: geometry.size.height + 8)
                        .position(x: geometry.size.width * Self.fraction(0), y: geometry.size.height / 2)
                }
            }
            .frame(height: 16)
    }

    @ViewBuilder private var legend: some View {
        Label("Recovering", systemImage: "arrow.down.left")
            .foregroundStyle(isRecovering ? AnyShapeStyle(.green) : AnyShapeStyle(.secondary))
            .fontWeight(isRecovering ? .semibold : .regular)
            .font(.subheadline)
        Spacer(minLength: 8)
        Label("Using", systemImage: "arrow.up.right")
            .foregroundStyle(isUsing ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
            .fontWeight(isUsing ? .semibold : .regular)
            .font(.subheadline)
    }

    /// Without a sign: the side of the bar and the word tell the direction.
    static func text(_ power: Double, _ formatter: ValueFormatter) -> String {
        formatter.format(abs(power), unit: "kW", decimals: 1).text
    }

    private var spokenValue: Text {
        guard let power else { return Text("Not available now") }
        let text = Self.text(power, formatter)
        return isRecovering ? Text("Recovering \(text)") : Text("Using \(text)")
    }
}
