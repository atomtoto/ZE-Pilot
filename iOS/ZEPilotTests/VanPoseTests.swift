import Foundation
import RealityKit
import SwiftUI
import Testing
import UIKit
@testable import ZEPilot

struct VanPoseTests {
    private let poses = AppIcon.Angle.allCases.map(\.pose)

    /// The van must visibly turn at each choice.
    @Test func neighboursAreFarApart() {
        for (first, next) in zip(poses, poses.dropFirst()) {
            #expect(abs(first.azimuth - next.azimuth) >= 40)
        }
    }

    @Test func pagesGiveTheirPose() {
        for (page, pose) in poses.enumerated() { #expect(VanPose.at(Double(page), of: poses) == pose) }
        // The pages bounce at both ends.
        #expect(VanPose.at(-0.4, of: poses) == poses.first)
        #expect(VanPose.at(99, of: poses) == poses.last)
        let half = VanPose.at(0.5, of: poses)
        #expect(abs(half.azimuth - (poses[0].azimuth + poses[1].azimuth) / 2) < 0.001)
    }

    @Test func cameraFacesTheSideOfItsAngle() {
        #expect(AppIcon.Angle.front.pose.camera.z > 7)
        #expect(AppIcon.Angle.side.pose.camera.x > 20)
        #expect(AppIcon.Angle.rear34.pose.camera.z < -7)
        #expect(AppIcon.Angle.top.pose.camera.y > 9)
    }

    /// Whatever the frame rate, the van arrives without passing its goal.
    @Test(arguments: [1.0 / 120, 1.0 / 60, 1.0 / 10])
    func settlesWithoutOvershoot(step: TimeInterval) {
        let goal = AppIcon.Angle.rear34.pose
        var follower = VanPose.Follower(AppIcon.Angle.front.pose), last: Float = 0
        for _ in 0..<Int(1.5 / step) {
            follower.follow(goal, for: step)
            #expect(follower.pose.azimuth >= last && follower.pose.azimuth <= goal.azimuth + 0.001)
            last = follower.pose.azimuth
        }
        #expect(abs(last - goal.azimuth) < 0.1)
    }

    /// The picture of the icon is there at rest, the van in 3D only between two icons.
    @Test func showsTheVanOnlyWhileItTurns() {
        let van = VanScene(.front34)
        van.begin()
        func wait(_ seconds: Double) { for _ in 0..<Int(seconds * 60) { van.step(1 / 60) } }
        wait(1)
        #expect(!van.isTurning && van.angle == .front34)
        van.turn(to: 3)
        wait(0.05)
        #expect(van.isTurning && van.angle == .front34, "The first picture is the one that goes away")
        wait(2)
        #expect(!van.isTurning && van.angle == .rear34)

        van.turn(to: 3.4)
        wait(3)
        #expect(van.isTurning, "Held between two icons")
        van.turn(to: 3)
        wait(2)
        #expect(!van.isTurning && van.angle == .rear34)
        van.turn(to: 5.3)
        wait(2)
        #expect(!van.isTurning && van.angle == .front, "The pages bounce at the end")
    }

    /// The new picture is put in place before it appears.
    @Test func changesThePictureOutOfSight() {
        let van = VanScene(.front34)
        van.begin()
        van.turn(to: 1)
        var framesInPlace = 0
        for _ in 0..<240 where van.isTurning || van.angle == .front34 {
            van.step(1 / 120)
            if van.isTurning, van.angle == .side { framesInPlace += 1 }
        }
        #expect(framesInPlace >= 3 && !van.isTurning)
    }

    /// Before the model is there, or with less motion.
    @Test func followsThePagesWithoutTheModel() {
        let van = VanScene(.front34)
        van.turn(to: 0.4)
        #expect(van.angle == .front34)
        van.turn(to: 0.6)
        #expect(van.angle == .side && !van.isTurning)
    }

    /// The model arrives in the middle of a swipe: the van starts as in the picture it replaces.
    @Test func startsFromThePictureThatIsShown() {
        let van = VanScene(.front34)
        van.turn(to: 0.6)
        van.begin()
        #expect(van.angle == .side && van.follower.pose == AppIcon.Angle.side.pose)
    }

    /// Less motion is asked for while the van turns.
    @Test func endsOnTheIconThatIsChosen() {
        let van = VanScene(.front34)
        van.begin()
        van.turn(to: 3)
        for _ in 0..<20 { van.step(1 / 60) }
        #expect(van.isTurning && van.angle == .front34)
        van.end()
        #expect(!van.isTurning && van.angle == .rear34)
    }

    @Test func everyIconHasItsPicture() throws {
        for icon in AppIcon.all {
            let picture = try #require(UIImage(named: icon.pictureName), "\(icon.pictureName)")
            #expect(picture.size == CGSize(width: 280, height: 280) && picture.scale == 3)
        }
    }

    /// The names the headlights are found by, and a model as big as the van.
    @MainActor @Test func modelIsInTheApp() async throws {
        let van = try await Entity(named: "KangooZE")
        #expect(van.findEntity(named: "Optique") != nil && van.findEntity(named: "Eclair") != nil)
        let size = van.visualBounds(relativeTo: nil).extents
        #expect((3.5...4.5).contains(size.z) && (1.6...2.3).contains(size.x) && (1.5...2.0).contains(size.y))
    }

    /// Its updates must not keep the scene once its screen is closed.
    @Test func leavesTheMemoryWithItsScreen() async throws {
        let screen = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: screen)
        weak var scene: VanScene?
        do {
            let van = VanScene(.front34)
            scene = van
            window.rootViewController = UIHostingController(rootView: RealityView { content in
                content.camera = .virtual
                van.start(in: content)
            })
            window.isHidden = false
            try await expectEventually { van.isReady }
        }
        #expect(scene != nil)
        window.rootViewController = nil
        window.isHidden = true
        try await expectEventually { scene == nil }
    }
}
