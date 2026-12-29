import Foundation
import simd

/// Where the camera stands around the van. Azimuth 0 faces the front, 90 the left side.
struct VanPose: Equatable {
    /// Every number in one vector, so that poses mix and move in one step. Distance and width are
    /// kept as logarithms: a zoom then feels even.
    private var numbers: SIMD8<Float>

    /// - Parameters:
    ///   - azimuth: degrees around the van.
    ///   - elevation: degrees above the ground.
    ///   - distance: metres to `target`.
    ///   - halfWidth: tangent of half the field of view.
    ///   - target: what the camera looks at: x to the left of the van, y up, z to the front.
    ///   - keyLight: degrees from the camera to the main light.
    init(azimuth: Float, elevation: Float, distance: Float, halfWidth: Float, target: SIMD3<Float>, keyLight: Float = 45) {
        numbers = [azimuth, elevation, log(distance), log(halfWidth), target.x, target.y, target.z, keyLight]
    }

    var azimuth: Float { numbers[0] }
    var elevation: Float { numbers[1] }
    var target: SIMD3<Float> { [numbers[4], numbers[5], numbers[6]] }
    /// Degrees.
    var fieldOfView: Float { 2 * atan(exp(numbers[3])) * 180 / .pi }
    var camera: SIMD3<Float> { target + exp(numbers[2]) * Self.direction(azimuth: azimuth, elevation: elevation) }
    /// From the van to the main light, 52° above the ground like in the icons.
    var light: SIMD3<Float> { Self.direction(azimuth: azimuth - numbers[7], elevation: 52) }

    private static func direction(azimuth: Float, elevation: Float) -> SIMD3<Float> {
        let a = azimuth * .pi / 180, e = elevation * .pi / 180
        return [cos(e) * sin(a), sin(e), cos(e) * cos(a)]
    }

    /// The pose at a place of the picker: 1.5 is half way between the second and the third angle.
    static func at(_ page: Double, of poses: [VanPose]) -> VanPose {
        let page = min(max(page, 0), Double(poses.count - 1))
        let first = Int(page), next = min(first + 1, poses.count - 1)
        var pose = poses[first]
        pose.numbers += (poses[next].numbers - pose.numbers) * Float(page - Double(first))
        return pose
    }

    /// So close that one can take the place of the other without a jump.
    func isNear(_ other: VanPose) -> Bool {
        let gap = (numbers - other.numbers) / Self.nearness
        return gap.max() < 1 && gap.min() > -1
    }

    private static let nearness: SIMD8<Float> = [2, 2, 0.04, 0.04, 0.03, 0.03, 0.03, 6]

    /// Follows a pose like a spring that never overshoots.
    struct Follower {
        private(set) var pose: VanPose
        private var speed = SIMD8<Float>.zero
        /// Per second. The van settles in about 0.8 s.
        private static let stiffness: Float = 7

        init(_ pose: VanPose) { self.pose = pose }

        mutating func follow(_ goal: VanPose, for time: TimeInterval) {
            let time = Float(time), decay = exp(-Self.stiffness * time)
            let gap = pose.numbers - goal.numbers
            let pull = (speed + Self.stiffness * gap) * time
            speed = (speed - Self.stiffness * pull) * decay
            pose.numbers = goal.numbers + (gap + pull) * decay
        }

        mutating func jump(to goal: VanPose) { self = Follower(goal) }
    }
}
