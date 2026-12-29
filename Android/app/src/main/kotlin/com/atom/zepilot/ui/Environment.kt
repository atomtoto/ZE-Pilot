package com.atom.zepilot.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.atom.zepilot.R
import com.atom.zepilot.core.LocalizedText
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.AppSettings
import com.atom.zepilot.model.Formatter
import java.util.Locale

/** The state every screen shows a part of. */
val LocalApp = staticCompositionLocalOf<AppModel> { error("Provided once the app is loaded") }

/** Writes numbers and dates in the owner's language and units. */
val LocalFormatter = staticCompositionLocalOf<Formatter> { error("Provided once the app is loaded") }

/**
 * Follows the language the texts are shown in, which is not always the first of the phone, with
 * the owner's region for the numbers.
 */
@Composable
fun rememberFormatter(settings: AppSettings): Formatter {
    val language = stringResource(R.string.app_language)
    val locales = LocalConfiguration.current.locales
    return remember(language, locales, settings.distanceUnit, settings.temperatureUnit) {
        val locale = List(locales.size()) { locales[it] }.firstOrNull { it.language == language } ?: Locale.forLanguageTag(language)
        Formatter(locale, settings.distanceUnit, settings.temperatureUnit)
    }
}

/** A text of the vehicle definition. */
@Composable
fun textOf(text: LocalizedText): String = LocalFormatter.current.text(text)
