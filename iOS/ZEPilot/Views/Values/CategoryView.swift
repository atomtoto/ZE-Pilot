import SwiftUI
import ZEPilotCore

/// Every value of a category.
struct CategoryView: View {
    let category: SignalCategory

    @Environment(AppModel.self) private var model

    var body: some View {
        let signals = model.library.signals(in: category).filter { $0.isOffered(for: model.connection.layouts) }
        List(signals) { ValueRow(signal: $0, showsReliability: true) }
            .navigationTitle(Text(category.name))
            .navigationBarTitleDisplayMode(.inline)
            .demands(Set(signals.map(\.id)))
    }
}

/// Every value there is, to search by name.
struct AllValuesView: View {
    enum Filter: CaseIterable {
        case all, answered

        var name: LocalizedStringResource {
            switch self {
            case .all: "All"
            case .answered: "Answered"
            }
        }
    }

    @Environment(AppModel.self) private var model
    @State private var search = ""
    @State private var filter = Filter.all

    var body: some View {
        let signals = shownSignals
        List {
            Picker("All values", selection: $filter) {
                ForEach(Filter.allCases, id: \.self) { Text($0.name) }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets())
            ForEach(signals) { ValueRow(signal: $0, showsReliability: true) }
        }
        .overlay {
            if signals.isEmpty { ContentUnavailableView("No value matches", systemImage: "magnifyingglass") }
        }
        .searchable(text: $search)
        .autocorrectionDisabled()
        .navigationTitle("All values")
        .navigationBarTitleDisplayMode(.inline)
        .demands(demand)
    }

    /// Everything, whatever the search: the filter needs to know what answers.
    private var demand: Set<String> { Set(model.library.signals.map(\.id)) }

    private var shownSignals: [SignalInfo] {
        let connection = model.connection
        let search = search.trimmingCharacters(in: .whitespaces)
        return model.library.signals.filter { signal in
            guard signal.isOffered(for: connection.layouts) else { return false }
            guard search.isEmpty || signal.name.local.localizedStandardContains(search) || signal.id.localizedStandardContains(search)
            else { return false }
            return filter == .all || signal.readingIds.contains { connection.values[$0].hasAnswered }
        }
    }
}
