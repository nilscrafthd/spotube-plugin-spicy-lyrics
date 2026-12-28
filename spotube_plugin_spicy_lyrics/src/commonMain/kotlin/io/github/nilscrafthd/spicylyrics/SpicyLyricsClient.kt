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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.spotube.plugin_interfaces.host_apis.HttpClientAPI
import org.spotube.plugin_interfaces.host_apis.HttpMethod
import org.spotube.plugin_interfaces.host_apis.HttpResponse
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsResponse
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

/** A failure the user should see (shown by Spotube in place of the lyrics). */
class SpicyLyricsException(message: String) : Exception(message)

internal val spicyJson = Json {
    ignoreUnknownKeys = true
    isLenient = false
    explicitNulls = false
}

/**
 * Talks to the Spicy Lyrics developer API (or a proxy with the same paths) through the host's
 * HTTP client. Returns null when the API has no lyrics for a track; throws
 * [SpicyLyricsException] when it cannot answer (rate limit, refused key, server error), so a
 * failure is never mistaken for "no lyrics".
 */
class SpicyLyricsClient(private val http: HttpClientAPI) {

    suspend fun lyricsFor(config: SpicyLyricsConfig, track: MetadataTrack): LyricsResponse? = coroutineScope {
        // The canvas is asked alongside, so a slow answer never delays the lyrics by more than itself.
        val canvas = async { canvasFor(config, track) }
        val lyrics = lyricsOnlyFor(config, track)
        val canvasUrl = canvas.await()
        when {
            canvasUrl == null -> lyrics
            // A track without lyrics can still have a canvas worth showing.
            lyrics == null -> LyricsResponse(syncedLyrics = null, plainLyrics = null, canvasUrl = canvasUrl)
            else -> lyrics.copy(canvasUrl = canvasUrl)
        }
    }

    /**
     * The canvas video of [track] from the community proxy, or null for none. Never fails: a
     * canvas is an extra, so any problem here just means no video.
     */
    private suspend fun canvasFor(config: SpicyLyricsConfig, track: MetadataTrack): String? {
        if (!config.canvas || config.effectiveUrl == OFFICIAL_API_URL) return null
        val id = spotifyTrackIdOf(track.id, track.externalUri) ?: return null
        return try {
            val body = get(config, "/v1/canvas/${encodeComponent(id)}") ?: return null
            spicyJson.decodeFromString<SpicyCanvasBody>(body).canvasUrl
                ?.takeIf { it.startsWith("https://") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun lyricsOnlyFor(config: SpicyLyricsConfig, track: MetadataTrack): LyricsResponse? {
        // Spotify id first: community syncs belong to one Spotify release.
        val spotifyId = spotifyTrackIdOf(track.id, track.externalUri)
        val ids = listOfNotNull(spotifyId, normalizedIsrc(track.isrcCode)).distinct()

        for (id in ids) {
            val found = lyricsById(config, id) ?: continue
            // An ISRC stands for one release and can miss the community sync of another.
            if (spotifyId != null || found.isCommunity) return found.lyrics
            return (communitySyncOfAnotherRelease(config, track, found) ?: found).lyrics
        }
        val found = search(config, track) ?: return null
        return if (found in ids) null else lyricsById(config, found)?.lyrics
    }

    /** A community sync found by searching for [track], or null. Never fails: [current] is good enough. */
    private suspend fun communitySyncOfAnotherRelease(
        config: SpicyLyricsConfig,
        track: MetadataTrack,
        current: Found,
    ): Found? = try {
        search(config, track)
            ?.takeIf { it != current.spotifyId }
            ?.let { lyricsById(config, it) }
            ?.takeIf { it.isCommunity }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private class Found(val lyrics: LyricsResponse, val spotifyId: String?, val isCommunity: Boolean)

    private suspend fun lyricsById(config: SpicyLyricsConfig, id: String): Found? {
        val response = get(config, "/v1/lyrics/${encodeComponent(id)}") ?: return null
        val body = spicyJson.decodeFromString<SpicyEnvelope<SpicyLyricsBody>>(response).body ?: return null
        val lyrics = body.toLyricsResponse()
        if (lyrics.syncedLyrics.isNullOrEmpty() && lyrics.plainLyrics.isNullOrBlank()) return null
        return Found(lyrics, body.id, isCommunity = body.source == SOURCE_COMMUNITY)
    }

    /** Looks the track up by title/artist/album/duration; only an `exact` match is trusted. */
    private suspend fun search(config: SpicyLyricsConfig, track: MetadataTrack): String? {
        if (track.title.isBlank()) return null
        val query = buildList {
            add("title" to track.title)
            track.artists.firstOrNull()?.name?.takeIf { it.isNotBlank() }?.let { add("artist" to it) }
            track.album?.title?.takeIf { it.isNotBlank() }?.let { add("album" to it) }
            if (track.durationMs > 0) add("duration" to (track.durationMs / 1000.0).toString())
        }.joinToString("&") { (k, v) -> "$k=${encodeComponent(v)}" }
        val response = get(config, "/v1/tracks/search?$query") ?: return null
        val results = spicyJson.decodeFromString<SpicyEnvelope<SpicySearchBody>>(response).body?.results.orEmpty()
        return results.firstOrNull()?.takeIf { it.tier == "exact" }?.id
    }

    /** The response body, null for "not found", or a [SpicyLyricsException]. */
    private suspend fun get(config: SpicyLyricsConfig, path: String): String? {
        val headers = buildMap {
            put("Accept", "application/json")
            config.apiKey?.let { put("Authorization", "Bearer $it") }
        }
        val response: HttpResponse = try {
            http.request(HttpMethod.Get, config.effectiveUrl + path, headers, null)
        } catch (e: Exception) {
            throw SpicyLyricsException("Spicy Lyrics is not reachable. Check your connection or the API address in the plugin settings.")
        }
        return when (response.statusCode) {
            in 200..299 -> response.body
            400, 404 -> null // unknown id or no lyrics
            401, 403 -> throw SpicyLyricsException(
                if (errorCodeOf(response.body) in APPROVAL_ERRORS) {
                    if (config.apiKey != null) "Spicy Lyrics has not approved the app of your API key for this. Ask hi@spicylyrics.org for a Server app."
                    else "Spicy Lyrics has not approved the app of this proxy."
                } else if (config.apiKey != null) "Spicy Lyrics refused your API key. Check it in the plugin settings."
                else "The Spicy Lyrics proxy refused the request (HTTP ${response.statusCode})."
            )
            429 -> throw SpicyLyricsException("Spicy Lyrics rate limit reached. Try again in a minute.")
            else -> throw SpicyLyricsException("Spicy Lyrics answered HTTP ${response.statusCode}. Try again later.")
        }
    }
}

/** Refusals that no other key of the same app gets around: the app needs approval, or another type. */
private val APPROVAL_ERRORS = setOf("approved_only", "sdk_only")

/** The error code of an API answer (`Body.error`), or null when there is none to read. */
private fun errorCodeOf(body: String?): String? = try {
    body?.let { spicyJson.decodeFromString<SpicyEnvelope<SpicyErrorBody>>(it).body?.error }
} catch (e: Exception) {
    null
}

/** Percent-encodes [value] for a URL path segment or query value (RFC 3986 unreserved kept). */
internal fun encodeComponent(value: String): String = buildString {
    for (byte in value.encodeToByteArray()) {
        val c = byte.toInt() and 0xff
        val ch = c.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
            append(ch)
        } else {
            append('%')
            append(HEX[c shr 4])
            append(HEX[c and 0x0f])
        }
    }
}

private const val HEX = "0123456789ABCDEF"
