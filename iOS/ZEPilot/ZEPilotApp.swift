import SwiftUI

@main struct ZEPilotApp: App {
    /// Nil when the files of the app are damaged: without them nothing can be read safely.
    @State private var model = try? AppModel(library: .load())
    /// Of the whole app: a window in the background does not count while another is on screen.
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            if let model {
                RootView(model: model)
            } else {
                ContentUnavailableView(
                    "The vehicle data of this app is damaged. Reinstall ZE Pilot.", systemImage: "exclamationmark.triangle"
                )
            }
        }
        .onChange(of: scenePhase) {
            switch scenePhase {
            case .background: model?.didEnterBackground()
            case .active: model?.willEnterForeground()
            case .inactive: break
            @unknown default: break
            }
        }
    }
}
