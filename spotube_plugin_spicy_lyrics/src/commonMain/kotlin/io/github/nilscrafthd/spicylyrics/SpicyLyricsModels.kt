/*
 * Copyright (C) 2026 nilscrafthd and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package io.github.nilscrafthd.spicylyrics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsAttribution
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsContributor
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsLine
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsResponse
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsSyllable
import org.spotube.plugin_interfaces.plugin_apis.lyrics.syllablesToText
import kotlin.math.roundToLong

/*
 * Wire format of the official Spicy Lyrics developer API (`GET /v1/lyrics/{id}`,
 * `GET /v1/tracks/search`), https://developers.spicylyrics.org/docs. Times are seconds.
 * Only the fields the plugin maps are declared; the JSON reader ignores the rest.
 */

@Serializable
internal data class SpicyEnvelope<T>(
    @SerialName("Body") val body: T? = null,
    @SerialName("Status") val status: Int = 0,
)

/** `/v1/canvas/{trackId}` of the community proxy (not part of the Spicy Lyrics API). */
@Serializable
internal data class SpicyCanvasBody(val canvasUrl: String? = null)

@Serializable
internal data class SpicyContributor(
    val username: String,
    val url: String? = null,
)

@Serializable
internal data class SpicyUploadAttribution(
    @SerialName("Uploader") val uploader: SpicyContributor? = null,
    @SerialName("Maker") val maker: SpicyContributor? = null,
)

@Serializable
internal data class SpicySyllable(
    @SerialName("Text") val text: String,
    @SerialName("StartTime") val startTime: Double? = null,
    @SerialName("EndTime") val endTime: Double? = null,
    @SerialName("IsPartOfWord") val isPartOfWord: Boolean = false,
    @SerialName("TransliteratedText") val transliteratedText: String? = null,
    @SerialName("TransliteratedIsPartOfWord") val transliteratedIsPartOfWord: Boolean? = null,
)

@Serializable
internal data class SpicyVocalGroup(
    @SerialName("Syllables") val syllables: List<SpicySyllable> = emptyList(),
    @SerialName("StartTime") val startTime: Double? = null,
    @SerialName("EndTime") val endTime: Double? = null,
    @SerialName("TransliteratedText") val transliteratedText: String? = null,
)

/** One `Content` entry: a `SyllableLine` (Lead/Background) or a `LineLine` (Text). */
@Serializable
internal data class SpicyContentLine(
    @SerialName("OppositeAligned") val oppositeAligned: Boolean = false,
    @SerialName("Lead") val lead: SpicyVocalGroup? = null,
    @SerialName("Background") val background: List<SpicyVocalGroup>? = null,
    @SerialName("Text") val text: String? = null,
    @SerialName("StartTime") val startTime: Double? = null,
    @SerialName("EndTime") val endTime: Double? = null,
    @SerialName("TransliteratedText") val transliteratedText: String? = null,
)

@Serializable
internal data class SpicyStaticLine(
    @SerialName("Text") val text: String,
    @SerialName("TransliteratedText") val transliteratedText: String? = null,
)

/** The lyrics `Body`; [type] is `Syllable`, `Line` or `Static`. */
@Serializable
internal data class SpicyLyricsBody(
    @SerialName("Type") val type: String,
    /** The Spotify id of the release that answered, whichever id was asked for. */
    val id: String? = null,
    val source: String = "unknown",
    @SerialName("SongWriters") val songWriters: List<String>? = null,
    @SerialName("UploadAttribution") val uploadAttribution: SpicyUploadAttribution? = null,
    @SerialName("Content") val content: List<SpicyContentLine>? = null,
    @SerialName("Lines") val lines: List<SpicyStaticLine>? = null,
)

@Serializable
internal data class SpicyErrorBody(val error: String? = null)

@Serializable
internal data class SpicySearchResult(
    val id: String,
    val tier: String? = null,
)

@Serializable
internal data class SpicySearchBody(
    val results: List<SpicySearchResult> = emptyList(),
)

/** Credit roles, shown before the names (the API terms ask for uploader and maker). */
internal const val ROLE_UPLOADER = "Uploaded by"
internal const val ROLE_MAKER = "Made by"

internal const val SPICY_LYRICS_HOMEPAGE = "https://spicylyrics.org"

private fun SpicyContributor.toContributor(role: String): LyricsContributor? =
    username.takeIf { it.isNotBlank() }?.let {
        LyricsContributor(name = it, url = url?.takeIf { u -> u.startsWith("https://") }, role = role)
    }

private fun Double.toMillis(): Long = (this * 1000).roundToLong()

/** `source` of a community sync. */
internal const val SOURCE_COMMUNITY = "spicy_lyrics"

/** Provider names, as the Spicy Lyrics attribution rules ask them to be shown. */
internal fun spicySourceName(source: String): String? = when (source) {
    SOURCE_COMMUNITY -> "Spicy Lyrics"
    "apple_music" -> "Apple Music"
    "spotify" -> "Spotify"
    else -> null // "unknown": the UI says the source is unknown
}

private fun List<SpicySyllable>.toSyllables(groupStart: Double?, groupEnd: Double?): List<LyricsSyllable> {
    // Untimed syllables share their group's window evenly (rare; the API normally times all).
    val fallbackStart = (groupStart ?: firstNotNullOfOrNull { it.startTime } ?: 0.0).toMillis()
    val fallbackEnd = (groupEnd ?: lastOrNull()?.endTime ?: groupStart ?: 0.0).toMillis()
    val step = if (isEmpty()) 0L else (fallbackEnd - fallbackStart).coerceAtLeast(0) / size
    return mapIndexed { i, s ->
        val start = s.startTime?.toMillis() ?: (fallbackStart + step * i)
        val end = s.endTime?.toMillis() ?: (start + step)
        LyricsSyllable(
            time = start,
            endTime = maxOf(end, start),
            text = s.text.trim(),
            isPartOfWord = s.isPartOfWord && i != lastIndex
        )
    }.filter { it.text.isNotEmpty() }
}

private fun SpicyVocalGroup.romanized(): String? {
    transliteratedText?.takeIf { it.isNotBlank() }?.let { return it }
    if (syllables.none { it.transliteratedText != null }) return null
    return buildString {
        syllables.forEachIndexed { i, s ->
            append(s.transliteratedText ?: s.text)
            val joins = s.transliteratedIsPartOfWord ?: s.isPartOfWord
            if (!joins && i != syllables.lastIndex) append(' ')
        }
    }.trim().takeIf { it.isNotEmpty() }
}

/** Maps a `/v1/lyrics` body to Spotube's lyrics model. */
internal fun SpicyLyricsBody.toLyricsResponse(): LyricsResponse {
    val attribution = LyricsAttribution(
        provider = spicySourceName(source) ?: "",
        url = SPICY_LYRICS_HOMEPAGE.takeIf { source == SOURCE_COMMUNITY },
        contributors = listOfNotNull(
            uploadAttribution?.uploader?.toContributor(ROLE_UPLOADER),
            uploadAttribution?.maker?.toContributor(ROLE_MAKER),
        ).takeIf { it.isNotEmpty() },
    )
    val writers = songWriters?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }

    return when (type) {
        "Syllable" -> {
            val lines = content.orEmpty().mapNotNull { entry ->
                val lead = entry.lead ?: return@mapNotNull null
                val syllables = lead.syllables.toSyllables(lead.startTime, lead.endTime)
                if (syllables.isEmpty()) return@mapNotNull null
                val background = entry.background.orEmpty()
                    .flatMap { it.syllables.toSyllables(it.startTime, it.endTime) }
                    .takeIf { it.isNotEmpty() }
                val start = lead.startTime?.toMillis() ?: syllables.first().time
                val end = listOfNotNull(
                    lead.endTime?.toMillis(),
                    syllables.last().endTime,
                    background?.maxOf { it.endTime }
                ).max()
                LyricsLine(
                    time = minOf(start, background?.minOf { it.time } ?: start),
                    text = syllablesToText(syllables),
                    endTime = end,
                    syllables = syllables,
                    backgroundSyllables = background,
                    oppositeAligned = entry.oppositeAligned,
                    romanizedText = lead.romanized()
                )
            }.sortedBy { it.time }
            LyricsResponse(
                syncedLyrics = lines,
                plainLyrics = lines.joinToString("\n") { it.text },
                songwriters = writers,
                attribution = attribution
            )
        }

        "Line" -> {
            val lines = content.orEmpty().mapNotNull { entry ->
                val text = entry.text?.trim() ?: return@mapNotNull null
                val start = entry.startTime?.toMillis() ?: return@mapNotNull null
                LyricsLine(
                    time = start,
                    text = text,
                    endTime = entry.endTime?.toMillis(),
                    oppositeAligned = entry.oppositeAligned,
                    romanizedText = entry.transliteratedText?.takeIf { it.isNotBlank() }
                )
            }.sortedBy { it.time }
            LyricsResponse(
                syncedLyrics = lines,
                plainLyrics = lines.joinToString("\n") { it.text },
                songwriters = writers,
                attribution = attribution
            )
        }

        else -> LyricsResponse(
            syncedLyrics = null,
            plainLyrics = lines.orEmpty().joinToString("\n") { it.text },
            songwriters = writers,
            attribution = attribution
        )
    }
}

private val spotifyIdPattern = Regex("^[0-9A-Za-z]{22}$")
private val isrcPattern = Regex("^[A-Za-z]{2}[0-9A-Za-z]{3}[0-9]{7}$")

/** A Spotify track id from a bare id or a `spotify:track:` / open.spotify.com URI, else null. */
internal fun spotifyTrackIdOf(id: String?, externalUri: String?): String? {
    externalUri?.let { uri ->
        Regex("""(?:spotify:track:|open\.spotify\.com/(?:intl-[a-z-]+/)?track/)([0-9A-Za-z]{22})""")
            .find(uri)?.let { return it.groupValues[1] }
    }
    // A bare 22-char base62 id only counts when nothing says it is from another service.
    return id?.takeIf { spotifyIdPattern.matches(it) && externalUri.isNullOrBlank() }
}

internal fun normalizedIsrc(isrc: String?): String? =
    isrc?.trim()?.replace("-", "")?.uppercase()?.takeIf { isrcPattern.matches(it) }
