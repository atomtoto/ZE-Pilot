import SwiftUI

/// Where the diagnostic socket hides: the photo as it was taken, uncropped, for a full screen cover.
struct SocketPhotoView: View {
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
