import RealityKit
import SwiftUI

/// The 3D van of the icons, turned towards the pose it is given.
@Observable
final class VanScene {
    /// False until the model is on screen, or for ever if it cannot be read.
    private(set) var isReady = false

    @ObservationIgnored var goal: VanPose
    @ObservationIgnored var jumps = false

    @ObservationIgnored private var follower: VanPose.Follower
    @ObservationIgnored private var subscription: EventSubscription?
    @ObservationIgnored private var lamps: [(entity: ModelEntity, material: PhysicallyBasedMaterial)] = []
    private let camera = PerspectiveCamera()
    private let sun = DirectionalLight()
    private let studio = Entity()

    init(_ pose: VanPose) {
        goal = pose
        follower = VanPose.Follower(pose)
    }

    func load() async -> Entity? {
        guard let van = try? await Entity(named: "KangooZE"), let light = try? await Self.sky() else { return nil }
        let root = Entity()
        root.addChild(van)
        root.addChild(Self.shadow())
        root.addChild(camera)
        sun.shadow = DirectionalLightComponent.Shadow(maximumDistance: 30, depthBias: 2)
        root.addChild(sun)
        studio.components.set(ImageBasedLightComponent(source: .single(light)))
        root.addChild(studio)
        van.visit { entity in
            entity.components.set(ImageBasedLightReceiverComponent(imageBasedLight: studio))
            if Self.lampNames.contains(entity.name) || Self.lampNames.contains(entity.parent?.name ?? ""),
               let model = entity as? ModelEntity, let material = model.model?.materials.first as? PhysicallyBasedMaterial {
                lamps.append((model, material))
            }
        }
        place()
        return root
    }

    /// Call it once the model is in the view.
    func start(in content: RealityViewCameraContent) {
        // Weak, or the scene and its subscription would keep each other for ever.
        subscription = content.subscribe(to: SceneEvents.Update.self) { [weak self] in self?.step($0.deltaTime) }
        isReady = true
    }

    private func step(_ time: TimeInterval) {
        guard follower.pose != goal else { return }
        if jumps { follower.jump(to: goal) } else { follower.follow(goal, for: time) }
        place()
    }

    /// The headlights and the bolt shine on the dark icons, in yellow on the yellow ones.
    func light(isDark: Bool, accent: Accent) {
        for lamp in lamps {
            var material = lamp.material
            if isDark {
                material.emissiveColor = .init(color: accent == .yellow ? UIColor(red: 1, green: 0.82, blue: 0.38, alpha: 1) : .white)
                material.emissiveIntensity = 1.6
            }
            lamp.entity.model?.materials = [material]
        }
        sun.light.intensity = isDark ? 1100 : 3400
        sun.light.color = isDark ? UIColor(red: 0.72, green: 0.82, blue: 1, alpha: 1) : .white
        studio.components[ImageBasedLightComponent.self]?.intensityExponent = isDark ? -1.2 : 0.5
    }

    private func place() {
        let pose = follower.pose
        camera.look(at: pose.target, from: pose.camera, relativeTo: nil)
        camera.camera.fieldOfViewInDegrees = pose.fieldOfView
        sun.look(at: .zero, from: pose.light * 10, relativeTo: nil)
    }

    /// Names given by `MeshExport.swift`.
    private static let lampNames: Set = ["Optique", "Eclair"]

    /// A bright sky over a pale floor.
    private static func sky() async throws -> EnvironmentResource {
        let size = CGSize(width: 256, height: 128)
        let image = drawing(size) { context in
            let colors = [0.95, 0.80, 0.62, 0.30, 0.42].map { UIColor(white: $0, alpha: 1).cgColor }
            let sky = CGGradient(colorsSpace: nil, colors: colors as CFArray, locations: [0, 0.3, 0.49, 0.52, 1])!
            context.drawLinearGradient(sky, start: .zero, end: CGPoint(x: 0, y: size.height), options: [])
        }
        return try await EnvironmentResource(equirectangular: image)
    }

    /// A soft shadow under the van.
    private static func shadow() -> Entity {
        let size = CGSize(width: 256, height: 512)
        let image = drawing(size) { context in
            let car = CGRect(origin: .zero, size: size).insetBy(dx: 58, dy: 62)
            // The blur of a shape drawn outside of the picture.
            context.setShadow(offset: CGSize(width: size.width, height: 0), blur: 52, color: UIColor.black.withAlphaComponent(0.55).cgColor)
            context.addPath(UIBezierPath(roundedRect: car.offsetBy(dx: -size.width, dy: 0), cornerRadius: 30).cgPath)
            context.fillPath()
        }
        guard let texture = try? TextureResource(image: image, options: .init(semantic: .color)) else { return Entity() }
        var material = UnlitMaterial(texture: texture)
        material.blending = .transparent(opacity: .init(scale: 1))
        let plane = ModelEntity(mesh: .generatePlane(width: 3.3, depth: 5.6), materials: [material])
        plane.position = [0, 0.004, 0.08]
        return plane
    }

    private static func drawing(_ size: CGSize, _ draw: (CGContext) -> Void) -> CGImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).image { draw($0.cgContext) }.cgImage!
    }
}

private extension Entity {
    func visit(_ action: (Entity) -> Void) {
        action(self)
        children.forEach { $0.visit(action) }
    }
}
