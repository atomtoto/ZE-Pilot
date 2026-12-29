import SwiftUI

enum AppTab: String, CaseIterable {
    case overview, battery, diagnostics, recordings
}

/// Where a window is: its tab, and the sheet over it.
@Observable final class Navigation {
    enum Sheet: String, Identifiable {
        case welcome, connection, settings

        var id: String { rawValue }
    }

    var tab = AppTab.overview
    var sheet: Sheet?
}

/// Leads to the details of a value: a signal, or an element such as `cell.12`.
struct ValueRoute: Hashable {
    let readingId: String
}

extension View {
    /// Lets any row of a navigation stack lead to the details of a value.
    func valueDestinations() -> some View {
        navigationDestination(for: ValueRoute.self) { ValueDetailView(readingId: $0.readingId) }
    }
}
