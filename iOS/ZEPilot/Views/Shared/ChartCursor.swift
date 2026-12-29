import Charts
import SwiftUI

/// The reading under the finger: a line across the chart, with the moment and the value above it.
struct ChartCursor<Position: Plottable>: ChartContent {
    let position: Position
    let value: Double
    let moment: String
    let text: String

    var body: some ChartContent {
        RuleMark(x: .value("Updated", position))
            .foregroundStyle(Color.secondary)
            .lineStyle(StrokeStyle(lineWidth: 1))
            .annotation(position: .top, spacing: 0, overflowResolution: .init(x: .fit(to: .chart), y: .fit(to: .chart))) {
                HStack {
                    Text(moment).foregroundStyle(.secondary)
                    Text(text).fontWeight(.semibold)
                }
                .font(.caption)
                .monospacedDigit()
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 6))
            }
        PointMark(x: .value("Updated", position), y: .value("Now", value))
    }
}
