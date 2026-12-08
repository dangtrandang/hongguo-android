package com.hongguo.subengine.context

/** Known character entry tracked across episodes of the same series. */
data class CharacterProfile(
    val sourceName: String,
    val localizedName: String,
    val roleHint: String = "",
    val preferredSelfPronoun: String = "",
)

/** Directed addressing rule between two characters (crucial for Vietnamese pronouns). */
data class CharacterRelationship(
    val speaker: String,
    val listener: String,
    val speakerPronoun: String,
    val listenerPronoun: String,
)

/**
 * Domain or series-specific term with fixed Vietnamese translation.
 * Entries with [userConfirmed] = true take precedence over auto-suggested entries.
 */
data class GlossaryEntry(
    val sourceTerm: String,
    val targetTerm: String,
    val note: String = "",
    val userConfirmed: Boolean = false,
)

/** Persistent context payload attached to each batch translation request. */
data class SeriesContext(
    val seriesId: String,
    val seriesTitle: String = "",
    val synopsis: String = "",
    val languageFrom: String = "zh",
    val languageTo: String = "vi",
    val contextVersion: String = "v1",
    val characters: List<CharacterProfile> = emptyList(),
    val relationships: List<CharacterRelationship> = emptyList(),
    val glossary: List<GlossaryEntry> = emptyList(),
)

/**
 * Stores and updates character profiles and addressing rules across episodes.
 * MVP note: manual/structured storage only; automatic AI character inference is out of scope for MVP.
 */
interface CharacterMemory {
    suspend fun load(seriesId: String): SeriesContext
    suspend fun save(context: SeriesContext)
}

/** Provides series-level terminology overrides, prioritizing user-confirmed entries. */
interface Glossary {
    suspend fun entriesFor(seriesId: String): List<GlossaryEntry>
}
