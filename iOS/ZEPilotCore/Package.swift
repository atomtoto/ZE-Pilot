// swift-tools-version: 6.2
import PackageDescription

/// The protocol engine: adapter dialogue, ISO-TP, vehicle definition, decoding
/// and safety rules. No UI and no Bluetooth, so its tests run on the Mac.
let package = Package(
    name: "ZEPilotCore",
    platforms: [.iOS(.v26), .macOS(.v15)],
    products: [
        .library(name: "ZEPilotCore", targets: ["ZEPilotCore"])
    ],
    targets: [
        .target(name: "ZEPilotCore"),
        .testTarget(name: "ZEPilotCoreTests", dependencies: ["ZEPilotCore"])
    ]
)
