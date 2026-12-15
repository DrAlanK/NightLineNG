package com.nightline.ng.engines.api

// Imported names may already contain flag pairs. Keep the original for edits,
// matching and export, and render the corresponding image only in the UI.
private val countryPair = Regex("[🇦-🇿]{2}\\uFE0F?")
fun String.flagHint(): String? = countryPair.find(this)?.value?.let { pair ->
    buildString {
        for (i in listOf(0, 2)) append('A' + (pair.codePointAt(i) - 0x1F1E6))
    }
}
fun String.displayLabel(): String {
    if (!countryPair.containsMatchIn(this)) return this
    return countryPair.replace(this, "").trim().ifBlank { flagHint().orEmpty() }
}
val ProfileConfig.label: String get() = name.displayLabel()
