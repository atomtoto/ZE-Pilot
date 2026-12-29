import AtomShared
import SwiftUI

/// What ZE Pilot fills in for the feedback form of Atom's apps.
enum AppFeedback {
    /// The Formspree form of ZE Pilot. `nil` until it exists: the form then keeps Send off, and
    /// offers a GitHub issue and an email instead.
    static let formspreeEndpoint: URL? = nil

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
