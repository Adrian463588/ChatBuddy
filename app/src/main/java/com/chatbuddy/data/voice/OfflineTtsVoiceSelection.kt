package com.chatbuddy.data.voice

import java.util.Locale

/** Android voice metadata projected into a pure, testable selection policy. */
internal data class OfflineTtsVoice<T>(
    val value: T,
    val name: String,
    val locale: Locale,
    val requiresNetwork: Boolean,
    val installed: Boolean,
    val quality: Int = 0,
    val latency: Int = 0
)

internal fun offlineTtsLocale(languageTag: String): Locale? {
    val tag = languageTag.trim().replace('_', '-')
    if (tag.isEmpty() || tag.equals("auto", ignoreCase = true)) return null
    val locale = runCatching { Locale.Builder().setLanguageTag(tag).build() }.getOrNull()
        ?: return null
    return locale.takeIf { it.language.isNotEmpty() && it.language != "und" }
}

private fun canonicalLanguage(locale: Locale): String = when (val language = locale.language) {
    "in" -> "id"
    else -> language
}

internal fun <T> selectOfflineTtsVoice(
    voices: Iterable<OfflineTtsVoice<T>>,
    languageTag: String
): OfflineTtsVoice<T>? {
    val target = offlineTtsLocale(languageTag) ?: return null
    val language = canonicalLanguage(target)
    val country = target.country.ifEmpty {
        when (language) {
            "id" -> "ID"
            "en" -> "US"
            else -> ""
        }
    }
    return voices.asSequence()
        .filter { it.installed && !it.requiresNetwork && canonicalLanguage(it.locale) == language }
        .sortedWith(
            compareBy<OfflineTtsVoice<T>> {
                when {
                    target.script.isEmpty() || it.locale.script == target.script -> 0
                    it.locale.script.isEmpty() -> 1
                    else -> 2
                }
            }.thenBy {
                when {
                    country.isEmpty() || it.locale.country == country -> 0
                    it.locale.country.isEmpty() -> 1
                    else -> 2
                }
            }.thenByDescending { it.quality }
                .thenBy { it.latency }
                .thenBy { it.name }
        )
        .firstOrNull()
}
