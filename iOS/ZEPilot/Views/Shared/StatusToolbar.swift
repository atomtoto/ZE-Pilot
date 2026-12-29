import SwiftUI
import ZEPilotCore

/// What every tab has in its toolbar: the connection and the recording.
struct StatusToolbar: ToolbarContent {
    /// The Overview has room for the name of the adapter.
    var showsAdapter = false

    var body: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) { ConnectionButton(showsAdapter: showsAdapter) }
        ToolbarItem(placement: .topBarTrailing) { RecordButton() }
    }
}

/// Tells the state of the connection and opens its sheet. In demo mode it is the "Demo" badge.
private struct ConnectionButton: View {
    let showsAdapter: Bool

    @Environment(AppModel.self) private var model
    @Environment(Navigation.self) private var navigation
    @Environment(\.accent) private var accent

    var body: some View {
        let connection = model.connection
        Button {
            navigation.sheet = .connection
        } label: {
            // A toolbar would only keep the icon of a label.
            HStack(spacing: 6) {
                Image(systemName: connection.isDemo && connection.isConnected ? "play.circle.fill" : connection.statusSymbol)
                if connection.isDemo {
                    Text("Demo")
                } else if showsAdapter, connection.isConnected, let adapter = connection.adapter {
                    Text(adapter.name)
                } else {
                    Text(connection.statusText)
                }
            }
            .lineLimit(1)
            .fontWeight(connection.isDemo ? .semibold : .regular)
        }
        .tint(connection.isDemo ? .orange : accent.color)
        .accessibilityValue(Text(connection.statusText))
    }
}

struct RecordButton: View {
    @Environment(AppModel.self) private var model
    @Environment(\.accent) private var accent

    var body: some View {
        let isRecording = model.recorder.isRecording
        Button(
            isRecording ? "Stop Recording" : "Start Recording",
            systemImage: isRecording ? "stop.circle.fill" : "record.circle"
        ) {
            Task { if isRecording { await model.stopRecording() } else { await model.startRecording() } }
        }
        .tint(isRecording ? .red : accent.color)
        .disabled(!isRecording && !model.connection.isConnected)
        .sensoryFeedback(.impact, trigger: isRecording)
    }
}

/// Shown above the tab bar of every tab while a recording is under way.
struct RecordingAccessory: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let recording = model.recorder.current {
            HStack {
                Label("Recording", systemImage: "record.circle")
                    .foregroundStyle(.red)
                    .symbolEffect(.pulse)
                Text(recording.start, style: .timer).monospacedDigit()
                Spacer()
                Button { Task { await model.stopRecording() } } label: {
                    Label("Stop", systemImage: "stop.fill")
                        .labelStyle(.iconOnly)
                        .frame(minWidth: 44, maxHeight: .infinity)
                        .contentShape(.rect)
                }
                .tint(.red)
            }
            .lineLimit(1)
            .padding(.leading)
        }
    }
}
