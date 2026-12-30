// Generated from Atom-Shared c13ab31 by scripts/sync-atom-shared.py. Do not edit.

package com.atom.zepilot.ui.about

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.atom.zepilot.R

internal class AtomLink(@param:StringRes val label: Int, @param:StringRes val url: Int, @param:DrawableRes val icon: Int)

internal class AtomApp(val name: String, @param:StringRes val description: Int, val url: String, @param:DrawableRes val icon: Int)

/** What Atom-Shared shows in the iOS app. */
internal object AtomShared {
    const val APP_NAME = "ZE Pilot"
    const val PAGE = "https://github.com/atomtoto/ZE-Pilot"
    val repository: String? = "https://github.com/atomtoto/ZE-Pilot"

    const val ABOUT_EMOJI = "🤟"
    const val SUPPORT_EMOJI = "💛"

    val links = listOf(
        AtomLink(R.string.atom_link_instagram, R.string.atom_link_instagram_url, R.drawable.ic_open_in_new),
        AtomLink(R.string.atom_link_twitter, R.string.atom_link_twitter_url, R.drawable.ic_open_in_new),
        AtomLink(R.string.atom_link_github, R.string.atom_link_github_url, R.drawable.atom_github),
        AtomLink(R.string.atom_about_portfolio, R.string.atom_link_portfolio_url, R.drawable.ic_open_in_new),
    )

    val apps = listOf(
        AtomApp("Better YouTube", R.string.atom_app_better_youtube, "https://github.com/atomtoto/Better-YouTube", R.drawable.atom_icon_better_youtube),
        AtomApp("BMS Pilot", R.string.atom_app_bms_pilot, "https://atomtoto.github.io/BMS-Pilot/support.html", R.drawable.atom_icon_bms_pilot),
        AtomApp("Eval", R.string.atom_app_eval, "https://github.com/atomtoto/Eval", R.drawable.atom_icon_eval),
        AtomApp("Refine", R.string.atom_app_refine, "https://github.com/atomtoto/Refine", R.drawable.atom_icon_refine),
    )

    /** Of the feedback form: the same as in the iOS app. */
    val formspreeEndpoint: String? = "https://formspree.io/f/mrpkjnaz"
    const val SUPPORT_EMAIL = "atom.dejonghe@ecomail.fr"
    const val GITHUB_REPOSITORY = "atomtoto/ZE-Pilot"
    const val GITHUB_REPOSITORY_IS_PUBLIC = true
}
