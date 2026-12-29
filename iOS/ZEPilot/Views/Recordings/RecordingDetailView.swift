import Charts
import CoreTransferable
import SwiftUI
import ZEPilotCore

struct RecordingDetailView: View {
    let metadata: RecordingMetadata

    @Environment(AppModel.self) private var model
    @State private var charts: [RecordingChart] = []
    @State private var state = LoadState.loading
    /// The same moment on every chart, in seconds.
    @State private var moment: Double?

    private enum LoadState { case loading, loaded, unreadable }

    var body: some View {
        List {
            SummarySection(metadata: metadata)
            switch state {
            case .loading:
                Section { ProgressView().frame(maxWidth: .infinity) }
            case .unreadable:
                Section { Label("This recording cannot be read", systemImage: "exclamationmark.triangle") }
            case .loaded:
                if charts.isEmpty { Section { Text("No value was recorded").foregroundStyle(.secondary) } }
                ForEach(charts) { chart in
                    Section { SeriesChart(chart: chart, duration: metadata.duration, moment: $moment) } header: { Text(chart.title) }
                }
            }
        }
        .navigationTitle(metadata.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                ShareLink(
                    item: RecordingFile(url: model.recorder.csvURL(metadata.id), start: metadata.start),
                    preview: SharePreview(metadata.title)
                ) {
                    Label("Share as CSV", systemImage: "square.and.arrow.up")
                }
            }
        }
        .task(id: metadata.id) {
            do {
                charts = RecordingChart.all(in: try await model.recorder.load(metadata.id))
                state = .loaded
            } catch {
                state = .unreadable
            }
        }
    }
}

/// The CSV file under a name that says what it is.
private struct RecordingFile: Transferable {
    let url: URL
    let start: Date

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .commaSeparatedText) { SentTransferredFile($0.url) }
            .suggestedFileName { file in
                "ZE Pilot \(file.start.formatted(.iso8601.year().month().day().time(includingFractionalSeconds: false).timeSeparator(.omitted).timeZoneSeparator(.omitted))).csv"
            }
    }
}

private struct SummarySection: View {
    let metadata: RecordingMetadata

    @Environment(\.valueFormatter) private var formatter
    @Environment(AppModel.self) private var model

    var body: some View {
        let summary = metadata.summary
        Section {
            LabeledContent("Van") {
                HStack {
                    Text(model.library.definition.variant(metadata.variant)?.name ?? "")
                    if metadata.isDemo { DemoMark() }
                }
            }
            LabeledContent("Duration", value: formatter.clock(seconds: metadata.duration))
            SummaryRow(title: "Distance", value: summary?.distance, unit: "km", decimals: 1)
            if let change = formatter.chargeChange(summary) { LabeledContent("Charge", value: change) }
            SummaryRow(title: "Energy used", value: summary?.energyUsed, unit: "kWh", decimals: 2)
            SummaryRow(
                title: metadata.wasCharging ? "Energy charged" : "Energy recovered",
                value: summary?.energyRecovered, unit: "kWh", decimals: 2
            )
            SummaryRow(title: "Consumption", value: metadata.consumption, unit: "kWh/100 km", decimals: 1)
            SummaryRow(title: "Highest power", value: summary?.maxPower, unit: "kW", decimals: 1)
            SummaryRow(title: "Highest speed", value: summary?.maxSpeed, unit: "km/h", decimals: 0)
            if let low = summary?.minBatteryTemperature, let high = summary?.maxBatteryTemperature {
                LabeledContent("Battery temperature", value: temperatures(low, high))
            }
        } header: {
            Text("Summary")
        } footer: {
            Text("Distance and energy are calculated by ZE Pilot from the live values.")
        }
    }

    private func temperatures(_ low: Double, _ high: Double) -> String {
        let first = formatter.format(low, unit: "°C", decimals: 0).text, last = formatter.format(high, unit: "°C", decimals: 0).text
        return first == last ? first : String(localized: "\(first) to \(last)")
    }
}

/// A line of the summary, absent when the van did not give what it needs.
private struct SummaryRow: View {
    let title: LocalizedStringResource
    let value: Double?
    let unit: String
    let decimals: Int

    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        if let value {
            LabeledContent { Text(formatter.format(value, unit: unit, decimals: decimals).text) } label: { Text(title) }
        }
    }
}

extension RecordingMetadata {
    /// The charge rose without the van moving.
    var wasCharging: Bool {
        guard let summary, let used = summary.energyUsed, let recovered = summary.energyRecovered else { return false }
        return (summary.distance ?? 0) < 0.1 && recovered > used
    }

    /// kWh/100 km. Over a few metres, the figure would mean nothing.
    var consumption: Double? {
        guard let summary, let distance = summary.distance, distance >= 1,
              let used = summary.energyUsed, let recovered = summary.energyRecovered else { return nil }
        return (used - recovered) / distance * 100
    }
}

/// One value over a recording.
struct RecordingChart: Identifiable {
    struct Point: Identifiable {
        let id: Int
        let elapsed: TimeInterval
        let value: Double
        /// Points of the same run follow each other without a gap.
        let run: Int
    }

    /// More would not show on a screen.
    private static let mostPoints = 600
    private static let longestGap: TimeInterval = 5

    let id: String
    let title: LocalizedStringResource
    let unit: String
    let decimals: Int
    let points: [Point]

    static func all(in recording: Recording) -> [RecordingChart] {
        [
            RecordingChart(SignalID.soc, "Charge", "%", 1, recording),
            RecordingChart(SignalID.power, "Power", "kW", 1, recording),
            RecordingChart(SignalID.speed, "Speed", "km/h", 0, recording),
            RecordingChart(SignalID.batteryTemperature, "Battery temperature", "°C", 0, recording),
        ].compactMap(\.self)
    }

    init?(_ id: String, _ title: LocalizedStringResource, _ unit: String, _ decimals: Int, _ recording: Recording) {
        let series = recording.series(id)
        guard series.count > 1 else { return nil }
        self.id = id
        self.title = title
        self.unit = unit
        self.decimals = decimals
        var run = 0, last: TimeInterval?
        let points = series.enumerated().map { index, sample in
            if let last, sample.elapsed - last > Self.longestGap { run += 1 }
            last = sample.elapsed
            return Point(id: index, elapsed: sample.elapsed, value: sample.value, run: run)
        }
        let step = max(1, points.count / Self.mostPoints)
        self.points = points.filter { $0.id.isMultiple(of: step) }
    }

    /// The point closest to a moment, unless nothing was recorded around it.
    func point(near moment: TimeInterval) -> Point? {
        let nearest = points.min { abs($0.elapsed - moment) < abs($1.elapsed - moment) }
        let spacing = points.count > 1 ? (points[points.count - 1].elapsed - points[0].elapsed) / Double(points.count - 1) : 0
        return nearest.flatMap { abs($0.elapsed - moment) <= max(Self.longestGap, spacing) ? $0 : nil }
    }
}

private struct SeriesChart: View {
    let chart: RecordingChart
    /// Seconds, the same for every chart so that their times line up.
    let duration: TimeInterval
    @Binding var moment: Double?

    @Environment(\.valueFormatter) private var formatter
    @Environment(\.accent) private var accent

    var body: some View {
        Chart {
            ForEach(chart.points) { point in
                LineMark(
                    x: .value("Duration", point.elapsed),
                    y: .value(Text(chart.title), formatter.convert(point.value, unit: chart.unit).value),
                    series: .value(Text(verbatim: "run"), point.run)
                )
                .foregroundStyle(accent.line)
            }
            if let point = moment.flatMap(chart.point(near:)) {
                ChartCursor(
                    position: point.elapsed,
                    value: formatter.convert(point.value, unit: chart.unit).value,
                    moment: formatter.clock(seconds: point.elapsed),
                    text: formatter.format(point.value, unit: chart.unit, decimals: chart.decimals).text
                )
                .foregroundStyle(accent.line)
            }
        }
        .chartXSelection(value: $moment)
        .chartXScale(domain: 0...max(1, duration))
        .chartXAxis {
            AxisMarks(values: .automatic(desiredCount: 4)) { value in
                AxisGridLine()
                AxisValueLabel { Text(formatter.clock(seconds: value.as(Double.self) ?? 0)) }
            }
        }
        .chartYScale(domain: .automatic(includesZero: chart.id == SignalID.power || chart.id == SignalID.speed))
        .chartYAxisLabel(formatter.convert(0, unit: chart.unit).unit ?? "")
        .frame(height: 170)
        .chartTextSize()
        .padding(.vertical, 8)
        .accessibilityLabel(Text(chart.title))
    }
}
