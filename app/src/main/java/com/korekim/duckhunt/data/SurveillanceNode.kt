package com.korekim.duckhunt.data

data class SurveillanceNode(
    val uid: String,
    val id: Long,
    val lat: Double,
    val lon: Double,
    val typeLabel: String,
    val manufacturerLabel: String,
    val tagsMap: Map<String, String>
) {
    val displayLabel: String
        get() = "$manufacturerLabel $typeLabel"

    val formattedTags: String
        get() = tagsMap.entries.joinToString("\n") { "${it.key}: ${it.value}" }
}
