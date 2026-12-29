import Charts
import SwiftUI
import ZEPilotCore

/// The voltages of the cells: how even they are says more about a battery than its charge.
struct CellsSections: View {
    @Environment(AppModel.self) private var model
    /// The number of the cell chosen on the map or on the chart.
    @State private var selection: Int?

    var body: some View {
        let summary = CellSummary(values: model.connection.values, count: model.variant?.cells ?? 0)
        Section("Cells") {
            if let signal = model.library.signal(DerivedSignal.cellDelta.id) {
                ValueRow(signal: signal, title: String(localized: "Spread"))
            }
            ExtremeCellRow(title: "Lowest cell", symbol: CellMap.lowestSymbol, number: summary.lowest)
            ExtremeCellRow(title: "Highest cell", symbol: CellMap.highestSymbol, number: summary.highest)
            if let signal = model.library.signal(DerivedSignal.cellAverage.id) {
                ValueRow(signal: signal, title: String(localized: "Average"))
            }
        }
        Section {
            if summary.readCount == 0 {
                Label("Cell voltages appear once the battery computer answers.", systemImage: "square.grid.3x3")
                    .foregroundStyle(.secondary)
            } else {
                CellMap(summary: summary, selection: $selection)
                if summary.average != nil { DeviationChart(summary: summary, selection: $selection) }
            }
        } header: {
            Text("Cell map")
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                Text("\(summary.readCount) of \(summary.cells.count) cells read").monospacedDigit()
                Text("Numbered as the battery computer reports them. The position in the pack is not published.")
            }
        }
    }
}

private struct ExtremeCellRow: View {
    let title: LocalizedStringResource
    let symbol: String
    let number: Int?

    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let number, let signal = model.library.signal(SignalID.cell) {
            NavigationLink(value: ValueRoute(readingId: signal.readingId(number))) {
                LabeledContent {
                    VStack(alignment: typeSize.valueAlignment) {
                        ValueText(store: model.connection.values[signal.readingId(number)], signal: signal).foregroundStyle(.primary)
                        Text(signal.elementName(number)).font(.footnote)
                    }
                } label: {
                    Label { Text(title) } icon: { Image(systemName: symbol) }
                }
            }
        }
    }
}

/// How far each cell is from the average.
private struct DeviationChart: View {
    let summary: CellSummary
    @Binding var selection: Int?

    @State private var position: Double?

    var body: some View {
        let scale = summary.scale
        Chart(summary.cells) { cell in
            if let deviation = summary.deviation(of: cell) {
                // Bars of a continuous axis would have no width.
                RectangleMark(
                    xStart: .value("Cells", Double(cell.number) - 0.35), xEnd: .value("Cells", Double(cell.number) + 0.35),
                    yStart: .value("Average", 0), yEnd: .value("Average", deviation * 1000)
                )
                .foregroundStyle(CellMap.color(deviation, scale: scale))
            }
        }
        .chartXScale(domain: 0...summary.cells.count + 1)
        .chartXSelection(value: $position)
        .onChange(of: position) {
            // The last cell stays chosen when the finger leaves.
            if let position { selection = min(max(Int(position.rounded()), 1), summary.cells.count) }
        }
        .chartXAxis { AxisMarks(values: [1, 24, 48, 72, summary.cells.count]) }
        .chartYAxisLabel { Text(verbatim: "mV") }
        .frame(height: 160)
        .chartTextSize()
        .padding(.vertical, 8)
        // The map above says the same, cell by cell.
        .accessibilityHidden(true)
    }
}
