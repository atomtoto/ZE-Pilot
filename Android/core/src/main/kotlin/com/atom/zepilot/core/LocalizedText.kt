package com.atom.zepilot.core

import kotlinx.serialization.Serializable

/** Languages of the vehicle definition. */
enum class Language {
    ENGLISH, FRENCH;

    companion object {
        /** English for every language the definition does not have. */
        fun of(languageTag: String): Language =
            if (languageTag.startsWith("fr", ignoreCase = true)) FRENCH else ENGLISH
    }
}

/** A text of the vehicle definition, in both of its languages. */
@Serializable
data class LocalizedText(val en: String, val fr: String) {
    fun text(language: Language): String = when (language) {
        Language.ENGLISH -> en
        Language.FRENCH -> fr
    }

    /** Applies the same change to both languages, for names that hold a number. */
    internal fun map(change: (String) -> String) = LocalizedText(change(en), change(fr))
}
