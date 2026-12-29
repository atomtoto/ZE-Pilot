#if DEBUG
import Foundation
import ZEPilotCore

/// `demo=driving tab=battery van=ze22 accent=yellow`: opens the app on a given screen, for screenshots.
struct LaunchOptions {
    var demo: DemoScenario?
    var tab: AppTab?
    var variant: VehicleVariant?
    var accent: Accent?

    static let current = LaunchOptions(arguments: ProcessInfo.processInfo.arguments)

    init(arguments: [String]) {
        func value(_ key: String) -> String? {
            arguments.first { $0.hasPrefix(key + "=") }.map { String($0.dropFirst(key.count + 1)) }
        }
        demo = value("demo").flatMap(DemoScenario.init)
        tab = value("tab").flatMap(AppTab.init)
        variant = value("van").flatMap(VehicleVariant.init)
        accent = value("accent").flatMap(Accent.init)
    }

    /// Returns true when the demo was started, which replaces the welcome.
    func apply(to model: AppModel, _ navigation: Navigation) -> Bool {
        if let variant { model.settings.variant = variant }
        if let accent { model.settings.accent = accent }
        if let tab { navigation.tab = tab }
        guard let demo else { return false }
        model.settings.hasSeenWelcome = true
        model.connect(to: .demo(demo))
        return true
    }
}
#endif
