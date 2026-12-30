import AtomShared
import SwiftUI

/// What ZE Pilot fills in for the feedback form of Atom's apps.
enum AppFeedback {
    /// The Formspree form of ZE Pilot.
    static let formspreeEndpoint: URL? = URL(string: "https://formspree.io/f/mrpkjnaz")

    static var destination: FeedbackDestination {
        FeedbackDestination(
            formspreeEndpoint: formspreeEndpoint,
            supportEmail: "atom.dejonghe@ecomail.fr",
            githubRepository: "atomtoto/ZE-Pilot",
            emailSubject: String(localized: "ZE Pilot feedback"),
            githubRepositoryIsPublic: true
        )
    }
}

struct FeedbackView: View {
    var body: some View { AtomShared.FeedbackView(destination: AppFeedback.destination) }
}

struct AboutMeView: View {
    var body: some View {
        AtomShared.AboutMeView(app: .zePilot) { FeedbackView() }
    }
}

/// No donation: the App Store only accepts tips made with In-App Purchase.
struct SupportView: View {
    var body: some View { AtomShared.SupportView(app: .zePilot) }
}
