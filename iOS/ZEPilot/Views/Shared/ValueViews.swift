import SwiftUI
import ZEPilotCore

extension EnvironmentValues {
    /// Writes numbers in the units of the owner.
    @Entry var valueFormatter = ValueFormatter()
}

/// The current value of a signal, or a dash with the reason why there is none.
struct ValueText: View {
    let store: ValueStore
    let signal: SignalInfo
    var showsReason = true

    @Environment(\.valueFormatter) private var formatter
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if store.isCurrent {
            Text(formatter.text(store.value, store.text, of: signal))
                .monospacedDigit()
                .contentTransition(.numericText())
        } else {
            VStack(alignment: typeSize.valueAlignment) {
                Text(verbatim: ValueFormatter.nothing)
                if showsReason { Text(store.absence.message).font(.caption) }
            }
            .foregroundStyle(.secondary)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(store.absence.message))
        }
    }
}

/// How well a value is known, as a small symbol.
struct ReliabilitySymbol: View {
    let reliability: Reliability
    let vanName: String

    var body: some View {
        Image(systemName: reliability.symbol)
            .font(.footnote)
            .foregroundStyle(.secondary)
            .accessibilityLabel(Text(reliability.title(vanName: vanName)))
    }
}

/// A row with a value, which leads to its details.
struct ValueRow: View {
    let signal: SignalInfo
    /// The element of an array, such as `cell.12`, when it is not the whole signal.
    var readingId: String?
    /// Replaces the name of the signal.
    var title: String?
    var showsReliability = false
    /// A second line under the name.
    var detail: String?

    @Environment(AppModel.self) private var model

    var body: some View {
        NavigationLink(value: ValueRoute(readingId: readingId ?? signal.id)) {
            LabeledContent {
                HStack {
                    if signal.isArray, readingId == nil {
                        ArraySummary(signal: signal)
                    } else {
                        ValueText(store: model.connection.values[readingId ?? signal.id], signal: signal)
                            .foregroundStyle(.primary)
                    }
                    if showsReliability {
                        ReliabilitySymbol(
                            reliability: signal.evidence(for: model.settings.variant, layouts: model.connection.layouts),
                            vanName: model.variant?.name ?? ""
                        )
                    }
                }
            } label: {
                Text(title ?? signal.name.local)
                if let detail { Text(detail) }
            }
        }
    }
}

/// The range of the elements of an array, or how many there are when they are not numbers.
private struct ArraySummary: View {
    let signal: SignalInfo

    @Environment(AppModel.self) private var model
    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        let values = signal.elementNumbers.compactMap { model.connection.values[signal.readingId($0)].value }
        if let lowest = values.min(), let highest = values.max(), signal.kind == .number {
            Text(formatter.range(lowest, highest, of: signal)).monospacedDigit().foregroundStyle(.primary)
        } else {
            Text(values.count, format: .number)
        }
    }
}
