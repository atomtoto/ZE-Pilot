import SwiftUI

extension View {
    /// Asks the van for these values while the view is on screen, and only then.
    func demands(_ ids: Set<String>) -> some View {
        modifier(DemandModifier(ids: ids))
    }
}

private struct DemandModifier: ViewModifier {
    let ids: Set<String>
    @Environment(AppModel.self) private var model
    @State private var owner = UUID()
    @State private var isVisible = false

    func body(content: Content) -> some View {
        content
            .onAppear {
                isVisible = true
                model.connection.setDemand(ids, for: owner)
            }
            .onChange(of: ids) { if isVisible { model.connection.setDemand(ids, for: owner) } }
            .onDisappear {
                isVisible = false
                model.connection.setDemand(nil, for: owner)
            }
    }
}
