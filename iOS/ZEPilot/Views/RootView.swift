import SwiftUI
import ZEPilotCore

struct RootView: View {
    let model: AppModel

    @State private var navigation = Navigation()

    var body: some View {
        TabView(selection: $navigation.tab) {
            Tab("Overview", systemImage: "bolt.car", value: AppTab.overview) { OverviewView() }
            Tab("Battery", systemImage: "minus.plus.batteryblock", value: AppTab.battery) { BatteryView() }
            Tab("Diagnostics", systemImage: "stethoscope", value: AppTab.diagnostics) { DiagnosticsView() }
            Tab("Recordings", systemImage: "chart.xyaxis.line", value: AppTab.recordings) { RecordingsView() }
        }
        .tabViewStyle(.sidebarAdaptable)
        .recordingAccessory(isEnabled: model.recorder.isRecording)
        .sheet(item: $navigation.sheet) { sheet in
            switch sheet {
            case .welcome: WelcomeView()
            case .connection: ConnectionSheet()
            case .settings: SettingsView()
            }
        }
        .modifier(AppEffects(model: model))
        .environment(model)
        .environment(navigation)
        .environment(\.valueFormatter, ValueFormatter(units: model.units))
        .environment(\.accent, model.settings.accent)
        .tint(model.settings.accent.color)
        .task { start() }
    }

    private func start() {
        #if DEBUG
        if LaunchOptions.current.apply(to: model, navigation) { return }
        #endif
        if model.settings.hasSeenWelcome {
            model.connectAutomatically()
        } else {
            navigation.sheet = .welcome
        }
    }
}

/// What follows the state of the app without drawing anything.
private struct AppEffects: ViewModifier {
    let model: AppModel

    func body(content: Content) -> some View {
        @Bindable var recorder = model.recorder
        content
            .onChange(of: model.needsScreen, initial: true) { UIApplication.shared.isIdleTimerDisabled = model.needsScreen }
            .onChange(of: model.settings.refreshRate) { model.connection.refreshRateDidChange() }
            .onChange(of: model.settings.variant) { model.variantDidChange() }
            .alert(
                Text("Recordings"), isPresented: $recorder.hasError, presenting: recorder.errorMessage
            ) { _ in
                Button("Done") {}
            } message: { Text($0) }
    }
}

private extension View {
    /// Above the tab bar where iOS can hide it again. iOS 26.0 cannot: the button of the toolbar
    /// then tells that a recording is under way.
    @ViewBuilder func recordingAccessory(isEnabled: Bool) -> some View {
        if #available(iOS 26.1, *) {
            tabViewBottomAccessory(isEnabled: isEnabled) { RecordingAccessory() }
        } else {
            self
        }
    }
}
