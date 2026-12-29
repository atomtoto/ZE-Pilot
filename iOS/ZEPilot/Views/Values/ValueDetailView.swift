import SwiftUI
import ZEPilotCore

/// Everything about one value: now, lately, and where it comes from.
struct ValueDetailView: View {
    let readingId: String

    @Environment(AppModel.self) private var model

    var body: some View {
        if let signal = model.library.signal(readingId) {
            let store = model.connection.values[readingId]
            let isWholeArray = signal.isArray && readingId == signal.id
            List {
                if isWholeArray {
                    ElementsSection(signal: signal)
                } else {
                    CurrentValueSection(store: store, signal: signal)
                    if signal.kind == .number { HistorySection(store: store, signal: signal) }
                }
                ExplanationSection(signal: signal)
                ReliabilitySection(signal: signal)
                OriginSection(signal: signal, store: isWholeArray ? nil : store)
                SourcesSection(signal: signal)
            }
            .navigationTitle(signal.name(of: readingId))
            .navigationBarTitleDisplayMode(.inline)
            .demands([readingId])
        }
    }
}

private struct CurrentValueSection: View {
    let store: ValueStore
    let signal: SignalInfo

    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: 4) {
                if store.isCurrent {
                    Text(formatter.text(store.value, store.text, of: signal))
                        .font(.system(.largeTitle, design: .rounded).bold())
                        .monospacedDigit()
                        .contentTransition(.numericText())
                        .textSelection(.enabled)
                } else {
                    Text(verbatim: ValueFormatter.nothing)
                        .font(.system(.largeTitle, design: .rounded).bold())
                        .accessibilityHidden(true)
                    Text(store.absence.message).foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } header: {
            Text("Now")
        }
    }
}

private struct HistorySection: View {
    let store: ValueStore
    let signal: SignalInfo

    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        let values = store.history.map(\.value)
        Section("Last minutes") {
            if store.history.count >= 3, let lowest = values.min(), let highest = values.max() {
                HistoryChart(samples: store.history, signal: signal).padding(.vertical, 8)
                LabeledContent("Lowest", value: formatter.format(lowest, of: signal).text)
                LabeledContent("Highest", value: formatter.format(highest, of: signal).text)
            } else {
                Label("The chart appears after a few readings.", systemImage: "chart.xyaxis.line")
                    .foregroundStyle(.secondary)
            }
        }
    }
}

private struct ExplanationSection: View {
    let signal: SignalInfo

    @Environment(AppModel.self) private var model

    var body: some View {
        let origins = signal.origins(for: model.connection.layouts)
        let texts = [origins.lazy.compactMap(\.signal.help).first, origins.lazy.compactMap(\.signal.note).first].compactMap { $0?.local }
        if !texts.isEmpty {
            Section { ForEach(texts, id: \.self) { Text($0) } }
        }
    }
}

private struct ReliabilitySection: View {
    let signal: SignalInfo

    @Environment(AppModel.self) private var model

    var body: some View {
        let reliability = signal.evidence(for: model.settings.variant, layouts: model.connection.layouts)
        Section("Reliability") {
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text(reliability.title(vanName: model.variant?.name ?? ""))
                    if let help = reliability.help { Text(help).font(.subheadline).foregroundStyle(.secondary) }
                }
            } icon: {
                Image(systemName: reliability.symbol)
            }
        }
    }
}

private struct OriginSection: View {
    let signal: SignalInfo
    /// Nil for a whole array, which has no reply of its own.
    let store: ValueStore?

    @Environment(AppModel.self) private var model

    var body: some View {
        Section("Where it comes from") {
            if let derived = signal.derived {
                ForEach(derived.inputs, id: \.self) { id in
                    if let input = model.library.signal(id) { ValueRow(signal: input) }
                }
            } else {
                ForEach(signal.origins(for: model.connection.layouts), id: \.self) { OriginRows(origin: $0) }
            }
            if let store {
                if !store.raw.isEmpty {
                    LabeledContent("Raw reply") { Text(Hex.spaced(store.raw)).monospaced().textSelection(.enabled) }
                }
                if let date = store.date {
                    LabeledContent("Updated") { Text(date, format: .dateTime.hour().minute().second()).monospacedDigit() }
                }
            }
        }
    }
}

private struct OriginRows: View {
    let origin: VehicleDefinition.SignalOrigin

    @Environment(AppModel.self) private var model

    var body: some View {
        switch origin.source {
        case .request(let request):
            if let ecu = model.library.definition.ecu(request.ecuId) {
                LabeledContent("Computer") {
                    Text(ecu.name.local)
                    if let layout = ecu.layouts.first(where: { $0.id == request.layoutId }) {
                        Text(layout.name.local).font(.footnote)
                    }
                }
            }
            LabeledContent("Request") { Text(Hex.spaced(request.send)).monospaced().textSelection(.enabled) }
        case .broadcast(let broadcast):
            LabeledContent("Broadcast frame") {
                Text(String(broadcast.frame, radix: 16, uppercase: true)).monospaced().textSelection(.enabled)
            }
        }
    }
}

private struct SourcesSection: View {
    let signal: SignalInfo

    @Environment(AppModel.self) private var model

    var body: some View {
        let ids = signal.origins(for: model.connection.layouts).flatMap(\.signal.sources)
        let sources = model.library.definition.sources.filter { ids.contains($0.id) }
        if !sources.isEmpty {
            Section("Sources") {
                ForEach(sources) { SourceLink(title: $0.title, address: $0.url) }
            }
        }
    }
}

/// The elements of an array, such as the cells, each with its own value.
private struct ElementsSection: View {
    let signal: SignalInfo

    @Environment(AppModel.self) private var model

    var body: some View {
        let layouts = model.connection.layouts
        let numbers = Set(signal.origins(for: layouts).compactMap(\.signal.array).flatMap { $0.firstIndex..<$0.firstIndex + $0.count })
        Section {
            ForEach(signal.elementNumbers.filter(numbers.contains), id: \.self) { number in
                ValueRow(signal: signal, readingId: signal.readingId(number), title: signal.elementName(number))
            }
        }
    }
}
