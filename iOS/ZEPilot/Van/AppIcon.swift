import SwiftUI

/// One of the icons of the app: a view of the van, on blue or on the yellow of the postal vans.
struct AppIcon: Hashable, Identifiable {
    /// In the order of the picker: the van makes a clear turn between two neighbours.
    enum Angle: String, CaseIterable, Identifiable {
        case front34 = "Avant34"
        case side = "Profil"
        case close = "Regard"
        case rear34 = "Arriere34"
        case top = "Plongee"
        case front = "Face"

        var id: Self { self }

        var name: LocalizedStringResource {
            switch self {
            case .front34: "Three-quarter front"
            case .front: "Front"
            case .side: "Side"
            case .rear34: "Three-quarter rear"
            case .top: "From above"
            case .close: "Close-up"
            }
        }

        /// Where the camera of the icon stands: `src/Views.swift` of Design/AppIcon, once the renderer
        /// has framed the van.
        var pose: VanPose {
            switch self {
            case .front34: VanPose(azimuth: 38, elevation: 14, distance: 10.179, halfWidth: 0.2073, target: [-0.1125, 0.7770, 0.1110])
            case .front: VanPose(azimuth: 0, elevation: 7, distance: 7.460, halfWidth: 0.2060, target: [0, 0.7796, 0.0086])
            case .side: VanPose(azimuth: 90, elevation: 4, distance: 20.361, halfWidth: 0.1117, target: [-0.0085, 0.9721, 0.0684], keyLight: 62)
            case .rear34: VanPose(azimuth: 142, elevation: 14, distance: 10.179, halfWidth: 0.2053, target: [-0.1151, 0.7045, -0.1360], keyLight: -48)
            case .top: VanPose(azimuth: 40, elevation: 42, distance: 12.861, halfWidth: 0.1749, target: [-0.0519, 0.8479, 0.0460])
            case .close: VanPose(azimuth: 32, elevation: 9, distance: 4.713, halfWidth: 0.2493, target: [0.35, 0.86, 1.75])
            }
        }
    }

    var angle: Angle
    var accent: Accent

    var id: String { assetName }
    var assetName: String { "ZEPilot\(angle.rawValue)\(accent == .yellow ? "Jaune" : "")" }
    /// Small, for a row of icons.
    var previewName: String { assetName + "Preview" }
    /// The icon as iOS shows it, made by Icon Composer (`build.sh` of Design/AppIcon).
    var pictureName: String { assetName + "Picture" }
    /// The name iOS wants: none for the main icon.
    var alternateName: String? { self == .main ? nil : assetName }

    static let main = AppIcon(angle: .front34, accent: .blue)
    static let all = Accent.allCases.flatMap { accent in Angle.allCases.map { AppIcon(angle: $0, accent: accent) } }

    static var current: AppIcon {
        let name = UIApplication.shared.alternateIconName
        return all.first { $0.alternateName == name } ?? .main
    }

    /// The background of the icons, from `THEMES` in `make_icons.py`.
    static func background(_ accent: Accent, isDark: Bool) -> LinearGradient {
        let (top, bottom): (Color, Color) = switch (accent, isDark) {
        case (.blue, false): (Color(.displayP3, red: 0.36, green: 0.66, blue: 0.93), Color(.displayP3, red: 0.10, green: 0.38, blue: 0.76))
        case (.blue, true): (Color(.displayP3, red: 0.085, green: 0.16, blue: 0.31), Color(.displayP3, red: 0.018, green: 0.042, blue: 0.105))
        case (.yellow, false): (Color(.displayP3, red: 1, green: 0.86, blue: 0.32), Color(.displayP3, red: 0.98, green: 0.74, blue: 0.10))
        case (.yellow, true): (Color(.displayP3, red: 0.21, green: 0.205, blue: 0.195), Color(.displayP3, red: 0.05, green: 0.049, blue: 0.046))
        }
        return LinearGradient(colors: [top, bottom], startPoint: .top, endPoint: .bottom)
    }
}
