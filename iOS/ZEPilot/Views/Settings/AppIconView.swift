import RealityKit
import SwiftUI

/// The icon of the app, chosen by turning the van, and the color it shares with the whole app.
struct AppIconView: View {
    private static let angles = AppIcon.Angle.allCases
    private static let poses = angles.map(\.pose)
    /// Of the van in 3D, which has the shape of an icon.
    private static let side = 280.0

    @Environment(AppModel.self) private var model
    @State private var angle = AppIcon.current.angle
    @State private var current = AppIcon.current
    @State private var van = VanScene(AppIcon.current.angle.pose)
    @State private var position = ScrollPosition(id: AppIcon.current.angle)

    /// The color changes at once in the app, the icon only with the button: iOS shows an alert each time.
    private var icon: AppIcon { AppIcon(angle: angle, accent: model.settings.accent) }

    var body: some View {
        @Bindable var settings = model.settings
        ScrollView {
            VStack(spacing: 24) {
                VanTile(icon: icon, van: van)
                    .overlay { pages }
                    .clipShape(.rect(cornerRadius: Self.side * 0.225))
                    .aspectRatio(1, contentMode: .fit)
                    .frame(maxWidth: Self.side)
                    .accessibilityElement()
                    .accessibilityLabel(Text(icon.angle.name))
                    .accessibilityAdjustableAction { direction in
                        guard let index = Self.angles.firstIndex(of: icon.angle) else { return }
                        let next = direction == .increment ? index + 1 : index - 1
                        if Self.angles.indices.contains(next) { turn(to: Self.angles[next]) }
                    }
                Text(icon.angle.name)
                    .font(.title2.bold())
                    .contentTransition(.opacity)
                    .animation(.default, value: icon.angle)
                    .accessibilityHidden(true)
                AngleStrip(icon: icon, choose: turn)
                Picker("Color", selection: $settings.accent) {
                    Text("Blue").tag(Accent.blue)
                    Text("Yellow").tag(Accent.yellow)
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 420)
            }
            .frame(maxWidth: .infinity)
            .padding()
        }
        .safeAreaBar(edge: .bottom) {
            Button { Task { await apply() } } label: {
                Text(icon == current ? "Current Icon" : "Use This Icon").frame(maxWidth: .infinity)
            }
            .buttonStyle(.accentGlass)
            .controlSize(.large)
            .disabled(icon == current)
            .frame(maxWidth: 420)
            .padding()
            .barTextSize()
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle("App icon")
        .navigationBarTitleDisplayMode(.inline)
        .sensoryFeedback(.selection, trigger: icon)
    }

    /// Empty pages over the van: their scrolling turns it, with the feel of any other page.
    private var pages: some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: 0) {
                ForEach(Self.angles) { angle in
                    Color.clear.contentShape(.rect).containerRelativeFrame([.horizontal, .vertical]).id(angle)
                }
            }
            .scrollTargetLayout()
        }
        .scrollIndicators(.hidden)
        .scrollTargetBehavior(.paging)
        .scrollPosition($position)
        .onScrollGeometryChange(for: Double.self) { geometry in
            geometry.containerSize.width > 0 ? geometry.contentOffset.x / geometry.containerSize.width : 0
        } action: { _, page in
            van.goal = VanPose.at(page, of: Self.poses)
            let index = min(max(Int(page.rounded()), 0), Self.angles.count - 1)
            if angle != Self.angles[index] { angle = Self.angles[index] }
        }
    }

    /// The pages jump there, and the van turns by the shortest way.
    private func turn(to angle: AppIcon.Angle) {
        position.scrollTo(id: angle)
    }

    private func apply() async {
        try? await UIApplication.shared.setAlternateIconName(icon.alternateName)
        // iOS may have refused: tell which icon is really there.
        current = .current
    }
}

/// The van in 3D on the background of its icon, or the picture of the icon until the model is there.
private struct VanTile: View {
    let icon: AppIcon
    let van: VanScene

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let isDark = colorScheme == .dark
        ZStack {
            AppIcon.background(icon.accent, isDark: isDark)
                .animation(.default, value: icon.accent)
            RealityView { content in
                content.camera = .virtual
                guard let root = await van.load() else { return }
                content.add(root)
                van.start(content.subscribe(to: SceneEvents.Update.self) { van.step($0.deltaTime) })
            } update: { _ in
                van.jumps = reduceMotion
                van.light(isDark: isDark, accent: icon.accent)
            }
            .opacity(van.isReady ? 1 : 0)
            if !van.isReady { Image(icon.previewName).resizable() }
        }
    }
}

private struct AngleStrip: View {
    let icon: AppIcon
    let choose: (AppIcon.Angle) -> Void

    var body: some View {
        HStack(spacing: 10) {
            ForEach(AppIcon.Angle.allCases) { angle in
                let isSelected = angle == icon.angle
                Button { choose(angle) } label: {
                    Image(AppIcon(angle: angle, accent: icon.accent).previewName)
                        .resizable()
                        .aspectRatio(1, contentMode: .fit)
                        .clipShape(.rect(cornerRadius: 12))
                        .padding(4)
                        .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(.tint, lineWidth: isSelected ? 3 : 0) }
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text(angle.name))
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
        }
        .frame(maxWidth: 420)
    }
}
