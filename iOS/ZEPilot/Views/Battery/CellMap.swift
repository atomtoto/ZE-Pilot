import SwiftUI
import ZEPilotCore

/// The cells side by side, colored by their distance to the average. Touch one to read it. There
/// is no drag here: it would keep the list from scrolling. The chart below has one.
struct CellMap: View {
    let summary: CellSummary
    @Binding var selection: Int?

    static let lowestSymbol = "arrowtriangle.down.fill"
    static let highestSymbol = "arrowtriangle.up.fill"
    private static let spacing = 4.0
    /// Row lengths that fill every row of 96 cells, and the width from which each one is used.
    private static let layouts = [(columns: 24, width: 700.0), (columns: 16, width: 480.0), (columns: 12, width: 0.0)]

    @State private var width = 0.0

    static func color(_ deviation: Double, scale: Double) -> Color {
        let share = min(1, abs(deviation) / scale)
        return Color(.systemGray4).mix(with: deviation < 0 ? .blue : .orange, by: share)
    }

    /// Before the first touch, the lowest cell: the one that limits the battery.
    private var selected: CellSummary.Cell? {
        (selection ?? summary.lowest).flatMap { number in summary.cells.first { $0.number == number } }
    }

    private var columns: Int { Self.layouts.first { width >= $0.width }?.columns ?? 12 }

    var body: some View {
        let columns = columns
        let rows = stride(from: 0, to: summary.cells.count, by: columns).map { Array(summary.cells[$0..<min($0 + columns, summary.cells.count)]) }
        VStack(alignment: .leading, spacing: 12) {
            CellCaption(summary: summary, cell: selected)
            Grid(horizontalSpacing: Self.spacing, verticalSpacing: Self.spacing) {
                ForEach(rows, id: \.first?.id) { row in
                    GridRow {
                        ForEach(row) { cell in
                            CellSquare(cell: cell, summary: summary, isSelected: cell == selected)
                        }
                    }
                }
            }
            .onGeometryChange(for: Double.self) { $0.size.width } action: { width = $0 }
            .contentShape(.rect)
            .onTapGesture { select(at: $0, columns: columns) }
            .sensoryFeedback(.selection, trigger: selection)
            CellLegend()
        }
        .padding(.vertical, 6)
    }

    private func select(at point: CGPoint, columns: Int) {
        let side = (width + Self.spacing) / Double(columns)
        guard side > 0, point.x >= 0, point.y >= 0 else { return }
        let column = min(columns - 1, Int(point.x / side)), row = Int(point.y / side)
        let number = row * columns + column + 1
        if number <= summary.cells.count { selection = number }
    }
}

private struct CellSquare: View {
    let cell: CellSummary.Cell
    let summary: CellSummary
    let isSelected: Bool

    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        let deviation = summary.deviation(of: cell)
        RoundedRectangle(cornerRadius: 5)
            .fill(deviation.map { CellMap.color($0, scale: summary.scale) } ?? Color(.systemGray6))
            .strokeBorder(.primary, lineWidth: isSelected ? 3 : 0)
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                if cell.number == summary.lowest || cell.number == summary.highest {
                    Image(systemName: cell.number == summary.lowest ? CellMap.lowestSymbol : CellMap.highestSymbol)
                        .resizable()
                        .scaledToFit()
                        .padding(7)
                        .foregroundStyle(.primary)
                }
            }
            .accessibilityElement()
            .accessibilityLabel("Cell \(cell.number)")
            .accessibilityValue(cell.voltage.map { Text(formatter.format($0, unit: "V", decimals: 3).text) } ?? Text("Not available now"))
    }
}

/// The cell under the finger. Without one it keeps its place, so that the map does not move.
private struct CellCaption: View {
    let summary: CellSummary
    let cell: CellSummary.Cell?

    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    title
                    Spacer()
                    voltage
                }
                VStack(alignment: .leading) {
                    title
                    voltage
                }
            }
            .font(.headline)
            Text("\(cell.flatMap(summary.deviation).map { volts($0, signed: true) } ?? ValueFormatter.nothing) from the average")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .monospacedDigit()
                .fixedSize(horizontal: false, vertical: true)
        }
        .opacity(cell == nil ? 0 : 1)
        .accessibilityHidden(true)
    }

    private var title: Text { Text("Cell \(cell?.number ?? 1)") }

    private var voltage: Text { Text(cell?.voltage.map(volts) ?? ValueFormatter.nothing).monospacedDigit() }

    private func volts(_ value: Double) -> String { volts(value, signed: false) }

    private func volts(_ value: Double, signed: Bool) -> String {
        formatter.number(value, decimals: 3, signed: signed) + "\u{A0}V"
    }
}

private struct CellLegend: View {
    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack { entries }
            VStack(alignment: .leading) { entries }
        }
        .labelStyle(.compact)
        .font(.caption)
        .accessibilityHidden(true)
    }

    @ViewBuilder private var entries: some View {
        Label("Lowest", systemImage: CellMap.lowestSymbol).foregroundStyle(.blue)
        Capsule()
            .fill(LinearGradient(colors: [.blue, Color(.systemGray4), .orange], startPoint: .leading, endPoint: .trailing))
            .frame(minWidth: 60, maxWidth: .infinity, minHeight: 6, maxHeight: 6)
        Label("Highest", systemImage: CellMap.highestSymbol).foregroundStyle(.orange)
    }
}
