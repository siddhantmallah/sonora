package com.sonora.player.data

/**
 * Which languages suggestions come in. You can pick them in Settings; until you do, it's the language you play most,
 * your region's, and English, so an all-Hindi listening history doesn't shut out everything else.
 */
object Languages {
    val ALL = listOf("Hindi", "English", "Punjabi", "Tamil", "Telugu", "Bengali", "Marathi", "Urdu", "K-pop", "J-pop", "Latin")

    /** What the recommender treats as yours (no penalty), kept current by the view model. */
    @Volatile var chosen: Set<String> = emptySet()

    fun regional(): String? = when (java.util.Locale.getDefault().country) {
        "IN" -> "Hindi"; "PK" -> "Urdu"; "BD" -> "Bengali"; "KR" -> "K-pop"; "JP" -> "J-pop"
        "BR", "PT" -> "Portuguese"; "ES", "MX", "AR", "CO", "CL", "PE" -> "Latin"; else -> null
    }

    /** [setting]: the comma list from Settings ("" = automatic). */
    fun pick(setting: String, profile: TasteProfile): List<String> {
        val set = setting.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (set.isNotEmpty()) return set
        return (profile.languages.take(1).map { it.name } + listOfNotNull(regional()) + "English").distinct().take(3)
    }
}
