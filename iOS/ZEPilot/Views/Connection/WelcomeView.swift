import SwiftUI
import ZEPilotCore

/// The first launch: which van, and how to plug in. Shown once.
struct WelcomeView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        @Bindable var settings = model.settings
        NavigationStack {
            Form {
                Section {
                    WelcomeHeader()
                        .frame(maxWidth: .infinity)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                }
                Section("Which van do you have?") { VanPicker(selection: $settings.variant) }
            }
            .safeAreaBar(edge: .bottom) {
                NavigationLink { PlugInPage() } label: { Text("Continue").frame(maxWidth: .infinity) }
                    .buttonStyle(.accentGlass)
                    .controlSize(.large)
                    .padding()
                    .barTextSize()
            }
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Skip") { dismiss() } } }
        }
        .onDisappear { model.settings.hasSeenWelcome = true }
    }
}

private struct WelcomeHeader: View {
    var body: some View {
        VStack(spacing: 12) {
            Image(.van).resizable().scaledToFit().frame(maxWidth: 260).accessibilityHidden(true)
            Text("Welcome to ZE Pilot").font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
            Text("See what your Kangoo Z.E. knows about itself: its battery, its charge, its motor and its faults.")
                .foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.center)
    }
}

private struct PlugInPage: View {
    @Environment(AppModel.self) private var model
    @Environment(Navigation.self) private var navigation
    @State private var isShowingSource = false

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 12) {
                    Label("Find the diagnostic socket between the two front seats, under a small cover.", systemImage: "carseat.left")
                    SocketPhoto { isShowingSource = true }
                }
                Label("Plug in the adapter and switch on the ignition.", systemImage: "key")
                Label(
                    "Unplug it when you leave the van, so that it does not drain the 12\u{A0}V battery.",
                    systemImage: "minus.plus.batteryblock"
                )
            }
            Section {
                Label("ZE Pilot reads the van. It changes nothing, unless you ask it to clear fault codes.", systemImage: "checkmark.shield")
            }
        }
        .navigationTitle("Plug in the adapter")
        .fullScreenCover(isPresented: $isShowingSource) {
            SocketSourcePhoto()
        }
        .safeAreaBar(edge: .bottom) {
            VStack(spacing: 12) {
                Button { navigation.sheet = .connection } label: { Text("Connect My Adapter").frame(maxWidth: .infinity) }
                    .buttonStyle(.accentGlass)
                Button {
                    model.connect(to: .demo(.driving))
                    navigation.sheet = nil
                } label: {
                    Text("Try the Demo").frame(maxWidth: .infinity)
                }
                .buttonStyle(.glass)
            }
            .controlSize(.large)
            .padding()
            .barTextSize()
        }
    }
}

/// The photo of the diagnostic socket. A tap shows the uncropped photo full screen.
private struct SocketPhoto: View {
    let showSource: () -> Void

    var body: some View {
        Button(action: showSource) {
            Image(.diagnosticSocket)
                .resizable()
                .scaledToFit()
                .clipShape(.rect(cornerRadius: 12))
        }
        .buttonStyle(.plain)
        .frame(maxWidth: .infinity)
        .accessibilityLabel("Centre console: the arrows point to the small cover under the ECO button, which hides the diagnostic socket.")
        .accessibilityHint("Shows the photo full screen")
    }
}

/// The photo as it was taken, uncropped, on a full screen.
private struct SocketSourcePhoto: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Image(.diagnosticSocketSource)
                .resizable()
                .scaledToFit()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityLabel("Centre console: the arrows point to the small cover under the ECO button, which hides the diagnostic socket.")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Close", systemImage: "xmark") { dismiss() }
                    }
                }
        }
        .preferredColorScheme(.dark)
    }
}
