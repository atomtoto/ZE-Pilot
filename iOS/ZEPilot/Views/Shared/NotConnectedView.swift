import SwiftUI

/// Fills a screen that has nothing to show without the van.
struct NotConnectedView: View {
    @Environment(AppModel.self) private var model
    @Environment(Navigation.self) private var navigation

    var body: some View {
        ContentUnavailableView {
            Label { Text(model.connection.problem?.title ?? "Connect your adapter") } icon: {
                Image(systemName: model.connection.problem?.symbol ?? "powerplug")
            }
        } description: {
            Text(model.connection.problem?.help ?? "Live values appear here once ZE Pilot is connected to the van.")
        } actions: {
            Button("Connect") { navigation.sheet = .connection }.buttonStyle(.accentProminent)
        }
    }
}
