package com.atom.zepilot.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.atom.zepilot.R
import com.atom.zepilot.model.Accent

/** The icons of the launcher. Each one is an alias of the activity in the manifest, by its name. */
enum class AppIcon(@param:DrawableRes val image: Int, @param:StringRes val label: Int, val accent: Accent = Accent.BLUE) {
    Avant34(R.mipmap.ic_launcher_avant34, R.string.set_icon_front34),
    Face(R.mipmap.ic_launcher_face, R.string.set_icon_front),
    Profil(R.mipmap.ic_launcher_profil, R.string.set_icon_side),
    Arriere34(R.mipmap.ic_launcher_arriere34, R.string.set_icon_rear34),
    Plongee(R.mipmap.ic_launcher_plongee, R.string.set_icon_top),
    Regard(R.mipmap.ic_launcher_regard, R.string.set_icon_close),
    Avant34Jaune(R.mipmap.ic_launcher_avant34_jaune, R.string.set_icon_front34, Accent.YELLOW),
    FaceJaune(R.mipmap.ic_launcher_face_jaune, R.string.set_icon_front, Accent.YELLOW),
    ProfilJaune(R.mipmap.ic_launcher_profil_jaune, R.string.set_icon_side, Accent.YELLOW),
    Arriere34Jaune(R.mipmap.ic_launcher_arriere34_jaune, R.string.set_icon_rear34, Accent.YELLOW),
    PlongeeJaune(R.mipmap.ic_launcher_plongee_jaune, R.string.set_icon_top, Accent.YELLOW),
    RegardJaune(R.mipmap.ic_launcher_regard_jaune, R.string.set_icon_close, Accent.YELLOW);

    private fun component(context: Context) = ComponentName(context, "com.atom.zepilot.icon.$name")

    companion object {
        /** The system keeps the choice. Without one, the manifest enables the first icon only. */
        fun current(context: Context): AppIcon = entries.firstOrNull {
            val state = context.packageManager.getComponentEnabledSetting(it.component(context))
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } ?: Avant34

        fun choose(icon: AppIcon, context: Context) {
            // The new one first: the launcher must never find the app without an icon.
            for (one in listOf(icon) + (entries - icon)) {
                context.packageManager.setComponentEnabledSetting(
                    one.component(context),
                    if (one == icon) {
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    } else {
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    },
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
