import SwiftUI
import ZEPilotCore

struct RecordingsView: View {
    @Environment(AppModel.self) private var model
    @State private var renaming: RecordingMetadata?
    @State private var newName = ""
    @State private var deleting: RecordingMetadata?

    var body: some View {
        let recorder = model.recorder
        NavigationStack {
            List {
                RecordingControlSection()
                if recorder.recordings.isEmpty {
                    if !recorder.isRecording { EmptySection() }
                } else {
                    Section {
                        ForEach(recorder.recordings) { recording in
                            NavigationLink(value: recording.id) { RecordingRow(recording: recording) }
                                .swipeActions {
                                    Button("Delete", systemImage: "trash", role: .destructive) { deleting = recording }
                                    Button("Rename", systemImage: "pencil") { rename(recording) }.tint(.gray)
                                }
                                .contextMenu {
                                    Button("Rename", systemImage: "pencil") { rename(recording) }
                                    Button("Delete", systemImage: "trash", role: .destructive) { deleting = recording }
                                }
                        }
                    }
                }
            }
            .navigationTitle("Recordings")
            .toolbar { StatusToolbar() }
            .navigationDestination(for: String.self) { id in
                if let recording = recorder.recordings.first(where: { $0.id == id }) { RecordingDetailView(metadata: recording) }
            }
            .alert("Name of the recording", isPresented: $renaming.isPresent, presenting: renaming) { recording in
                TextField("Name", text: $newName)
                Button("Cancel", role: .cancel) {}
                Button("Save") { Task { await recorder.rename(recording.id, to: newName) } }
            }
            .confirmationDialog(
                "Delete this recording?", isPresented: $deleting.isPresent, titleVisibility: .visible, presenting: deleting
            ) { recording in
                Button("Delete", role: .destructive) { Task { await recorder.delete(recording.id) } }
            } message: { _ in
                Text("This cannot be undone.")
            }
            .task { await recorder.refresh() }
        }
    }

    private func rename(_ recording: RecordingMetadata) {
        newName = recording.name ?? ""
        renaming = recording
    }
}

extension Optional {
    /// For alerts that present an item: closing them forgets it.
    var isPresent: Bool {
        get { self != nil }
        set { if !newValue { self = nil } }
    }
}

private struct EmptySection: View {
    var body: some View {
        Section {
            ContentUnavailableView(
                "No recordings", systemImage: "chart.xyaxis.line",
                description: Text("Record a drive or a charge to see it again here.")
            )
            .listRowBackground(Color.clear)
        }
    }
}

/// Starts a recording, or shows the one under way.
private struct RecordingControlSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let recorder = model.recorder
        Section {
            if let current = recorder.current {
                LabeledContent {
                    Text(current.start, style: .timer).monospacedDigit()
                } label: {
                    Label("Recording", systemImage: "record.circle").foregroundStyle(.red).symbolEffect(.pulse)
                }
                Button("Stop Recording", systemImage: "stop.fill") { Task { await model.stopRecording() } }
            } else {
                Button("Start Recording", systemImage: "record.circle") { Task { await model.startRecording() } }
                    .disabled(!model.connection.isConnected)
            }
        } footer: {
            Text(
                model.connection.isConnected
                    ? "Keep ZE Pilot open while it records. The van is not read in the background."
                    : "Connect to the van first."
            )
        }
    }
}

private struct RecordingRow: View {
    let recording: RecordingMetadata

    @Environment(\.valueFormatter) private var formatter

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(recording.title).font(.headline)
                if recording.isDemo { DemoMark() }
            }
            if recording.name != nil { Text(recording.dateText).font(.subheadline).foregroundStyle(.secondary) }
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 14) { facts }
                VStack(alignment: .leading, spacing: 4) { facts }
            }
            .labelStyle(.compact)
            .font(.subheadline)
            .foregroundStyle(.secondary)
        }
    }

    @ViewBuilder private var facts: some View {
        Label(formatter.clock(seconds: recording.duration), systemImage: "timer")
        if let distance = recording.summary?.distance {
            Label(formatter.format(distance, unit: "km", decimals: 1).text, systemImage: "road.lanes")
        }
        if let change = formatter.chargeChange(recording.summary) { Label(change, systemImage: "battery.75percent") }
    }
}

struct DemoMark: View {
    var body: some View {
        Text("Demo")
            .font(.caption.weight(.semibold))
            .padding(.horizontal, 8)
            .padding(.vertical, 2)
            .background(.orange.opacity(0.2), in: .capsule)
    }
}

extension RecordingMetadata {
    var dateText: String { start.formatted(date: .abbreviated, time: .shortened) }
    var title: String { name ?? dateText }
}

extension ValueFormatter {
    /// `82 % to 74 %`.
    func chargeChange(_ summary: RecordingSummary?) -> String? {
        guard let start = summary?.startSoc, let end = summary?.endSoc else { return nil }
        let first = format(start, unit: "%", decimals: 0).text, last = format(end, unit: "%", decimals: 0).text
        return String(localized: "\(first) to \(last)")
    }
}
