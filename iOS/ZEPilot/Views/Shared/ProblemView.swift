import SwiftUI

/// What prevents the connection, with the button that helps.
struct ProblemView: View {
    let problem: ConnectionProblem

    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL

    var body: some View {
        ContentUnavailableView {
            Label { Text(problem.title) } icon: { Image(systemName: problem.symbol) }
        } description: {
            Text(problem.help)
        } actions: {
            switch problem {
            case .bluetoothOff:
                Button("Turn On Bluetooth") { model.connection.bluetooth.askToTurnOn() }.buttonStyle(.bordered)
            case .bluetoothDenied, .localNetworkDenied:
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                }
                .buttonStyle(.bordered)
            case .bluetoothMissing, .unreachable, .silent, .notAnAdapter, .unsupported, .lost:
                EmptyView()
            }
        }
    }
}
