import RealityKit
import SwiftUI

/// The 3D van that turns from one icon to the next. At rest it leaves its place to the picture of the
/// icon, in which the van stands exactly the same.
@Observable
final class VanScene {
    /// False until the model is on screen, or for ever if it cannot be read.
    private(set) var isReady = false
    /// Whether the van is between two icons: only then is it to be seen.
    private(set) var isTurning = false
    /// The icon to show at rest: the last one the van stopped at. Without the van, the nearest one.
    private(set) var angle: AppIcon.Angle

    @ObservationIgnored private var goal: VanPose
    /// The icon the van will stop at, or nil between two of them.
    @ObservationIgnored private var stop: AppIcon.Angle?
    @ObservationIgnored private var restingTime = 0.0
    @ObservationIgnored private var leavingTime = 0.0
    @ObservationIgnored private(set) var follower: VanPose.Follower
    @ObservationIgnored private var subscription: EventSubscription?
    @ObservationIgnored private var skies: [Accent: EnvironmentResource] = [:]
    @ObservationIgnored private var lamps: [(entity: ModelEntity, material: PhysicallyBasedMaterial)] = []
    private let camera = PerspectiveCamera()
    private let sun = DirectionalLight()
    private let studio = Entity()
    private var root = Entity()

    private static let angles = AppIcon.Angle.allCases
    private static let poses = angles.map(\.pose)
    /// Seconds the picture takes to go away: the van waits, or both would be seen side by side.
    static let timeToLeave = 0.1
    /// Seconds at rest before the picture appears: it was put in place meanwhile, still hidden.
    private static let timeToAppear = 0.05
    /// Seconds at rest before nothing more is drawn behind the picture, which covers the van by then.
    private static let timeToCover = 0.5

    init(_ angle: AppIcon.Angle) {
        self.angle = angle
        stop = angle
        goal = angle.pose
        follower = VanPose.Follower(angle.pose)
    }

    /// Turns the van to a place of the picker: 1.5 is half way between the second and the third angle.
    func turn(to page: Double) {
        let page = min(max(page, 0), Double(Self.angles.count - 1))
        let nearest = page.rounded(), isThere = abs(page - nearest) < 0.01
        let nearestAngle = Self.angles[Int(nearest)]
        stop = isThere ? nearestAngle : nil
        goal = VanPose.at(isThere ? nearest : page, of: Self.poses)
        if !isReady, angle != nearestAngle { angle = nearestAngle }
    }

    func load() async -> Entity? {
        guard let van = try? await Entity(named: "KangooZE") else { return nil }
        for accent in Accent.allCases { skies[accent] = try? await Self.sky(over: accent) }
        root = Entity()
        lamps = []
        root.addChild(van)
        root.addChild(Self.shadow())
        root.addChild(camera)
        sun.shadow = DirectionalLightComponent.Shadow(maximumDistance: 30, depthBias: 2)
        root.addChild(sun)
        root.addChild(studio)
        van.visit { entity in
            entity.components.set(ImageBasedLightReceiverComponent(imageBasedLight: studio))
            if Self.lampNames.contains(entity.name) || Self.lampNames.contains(entity.parent?.name ?? ""),
               let model = entity as? ModelEntity, let material = model.model?.materials.first as? PhysicallyBasedMaterial {
                lamps.append((model, material))
            }
        }
        return root
    }

    /// Call it once the model is in the view.
    func start(in content: RealityViewCameraContent) {
        // Weak, or the scene and its subscription would keep each other for ever.
        subscription = content.subscribe(to: SceneEvents.Update.self) { [weak self] in self?.step($0.deltaTime) }
        begin()
    }

    /// From now on the van turns, first from the icon that is shown.
    func begin() {
        follower.jump(to: angle.pose)
        place()
        isReady = true
    }

    /// The model left the view: the pictures follow each other without it.
    func end() {
        subscription = nil
        if let stop { angle = stop }
        isTurning = false
        isReady = false
    }

    /// Moves the van, before each image.
    func step(_ elapsed: TimeInterval) {
        // After a late image, the van goes on from where it is seen.
        let time = min(elapsed, 0.05)
        if let stop, follower.pose.isNear(goal) {
            rest(at: stop, for: time)
        } else {
            restingTime = 0
            if !isTurning { leavingTime = 0 }
            // The van must be drawn behind the picture before the picture goes away.
            guard root.isEnabled else { return root.isEnabled = true }
            if !isTurning { isTurning = true }
            leavingTime += time
        }
        if root.isEnabled, !isTurning || leavingTime > Self.timeToLeave + 0.02 {
            follower.follow(goal, for: time)
            place()
        }
    }

    /// The van ends its turn while the picture comes over it.
    private func rest(at stop: AppIcon.Angle, for time: TimeInterval) {
        if angle != stop { angle = stop }
        restingTime += time
        if restingTime > Self.timeToAppear, isTurning { isTurning = false }
        if restingTime > Self.timeToCover, root.isEnabled { root.isEnabled = false }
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
        // At night the van takes the same blue tint on both backgrounds.
        if let sky = skies[isDark ? .blue : accent] {
            studio.components.set(ImageBasedLightComponent(source: .single(sky), intensityExponent: isDark ? -1.2 : 0.5))
        }
    }

    private func place() {
        let pose = follower.pose
        camera.look(at: pose.target, from: pose.camera, relativeTo: nil)
        camera.camera.fieldOfViewInDegrees = pose.fieldOfView
        sun.look(at: .zero, from: pose.light * 10, relativeTo: nil)
    }

    /// Names given by `MeshExport.swift`.
    private static let lampNames: Set = ["Optique", "Eclair"]

    /// A bright sky over a floor of the color of the icon, which shines on the van.
    private static func sky(over accent: Accent) async throws -> EnvironmentResource {
        let size = CGSize(width: 256, height: 128)
        let image = drawing(size) { context in
            // The floor is that of `Theme` in `src/Views.swift` of Design/AppIcon, where colors are linear,
            // with the light that gives the van the same tint as in the icons.
            let (red, green, blue) = accent == .yellow ? (0.80, 0.50, 0.07) : (0.20, 0.38, 0.62)
            let floor = [1.3, 1.6].map { light in
                let color = [red, green, blue].map { pow(min($0 * light, 1), 1 / 2.2) }
                return UIColor(red: color[0], green: color[1], blue: color[2], alpha: 1)
            }
            let colors = ([0.95, 0.80, 0.62].map { UIColor(white: $0, alpha: 1) } + floor).map(\.cgColor)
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
