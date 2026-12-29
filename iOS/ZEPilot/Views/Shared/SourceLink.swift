import SwiftUI

/// A publication the app learned something from.
struct SourceLink: View {
    let title: String
    let address: String

    var body: some View {
        if let url = URL(string: address) {
            Link(destination: url) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                        Text(address.replacing("https://", with: "")).font(.footnote).foregroundStyle(Color.secondary)
                    }
                    Spacer()
                    Image(systemName: "arrow.up.right").foregroundStyle(Color.secondary).accessibilityHidden(true)
                }
            }
        }
    }
}
