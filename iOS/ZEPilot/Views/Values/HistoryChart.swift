import Charts
import SwiftUI
import ZEPilotCore

/// The last ten minutes of a value.
struct HistoryChart: View {
    let samples: [ValueStore.Sample]
    let signal: SignalInfo

    @Environment(\.valueFormatter) private var formatter
    @Environment(\.accent) private var accent
    @State private var moment: Date?

    var body: some View {
        let unit = formatter.convert(0, unit: signal.unit).unit
        Chart {
            ForEach(samples) { sample in
                // A line only joins readings that follow each other: a gap stays a gap.
                LineMark(
                    x: .value("Updated", sample.date),
                    y: .value(signal.name.local, formatter.convert(sample.value, unit: signal.unit).value),
                    series: .value(Text(verbatim: "run"), sample.run)
                )
                .interpolationMethod(.linear)
                .foregroundStyle(accent.line)
            }
            if let sample = selected {
                ChartCursor(
                    position: sample.date,
                    value: formatter.convert(sample.value, unit: signal.unit).value,
                    moment: sample.date.formatted(date: .omitted, time: .standard),
                    text: formatter.format(sample.value, of: signal).text
                )
                .foregroundStyle(accent.line)
            }
        }
        .chartXSelection(value: $moment)
        .chartYScale(domain: .automatic(includesZero: false))
        .chartYAxisLabel(unit ?? "")
        .chartXAxis {
            AxisMarks(values: .automatic(desiredCount: 3)) { _ in
                AxisGridLine()
                AxisValueLabel(format: .dateTime.hour().minute().second())
            }
        }
        .frame(height: 200)
        .chartTextSize()
        .accessibilityLabel(signal.name.local)
    }

    /// The reading closest to the finger, unless nothing was read around that moment.
    private var selected: ValueStore.Sample? {
        guard let moment else { return nil }
        let nearest = samples.min { abs($0.date.timeIntervalSince(moment)) < abs($1.date.timeIntervalSince(moment)) }
        return nearest.flatMap { abs($0.date.timeIntervalSince(moment)) <= 30 ? $0 : nil }
    }
}
