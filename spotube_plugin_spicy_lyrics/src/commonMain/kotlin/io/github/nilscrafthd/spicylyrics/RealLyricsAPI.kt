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

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsAPI
import org.spotube.plugin_interfaces.plugin_apis.lyrics.LyricsResponse
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

/**
 * Lyrics from Spicy Lyrics: word-synced community syncs and Apple Music syncs, line-synced and
 * static lyrics otherwise. A miss returns null and an error is thrown, so Spotube shows what
 * happened; there is no silent fallback to another source.
 */
class RealLyricsAPI(
    private val client: SpicyLyricsClient,
    private val configStore: SpicyLyricsConfigStore,
) : LyricsAPI {
    // Small per-session cache: every search and lyrics call counts against the rate limit.
    // Errors are not cached, so a later open retries.
    private val lock = Mutex()
    private val cache = LinkedHashMap<String, LyricsResponse?>()
    private var cachedFor: SpicyLyricsConfig? = null

    override suspend fun getLyrics(track: MetadataTrack): LyricsResponse? {
        val config = configStore.load()
        val cacheKey = track.id
        lock.withLock {
            if (cachedFor != config) {
                cache.clear()
                cachedFor = config
            }
            if (cache.containsKey(cacheKey)) return cache[cacheKey]
        }
        val result = client.lyricsFor(config, track)
        lock.withLock {
            if (cachedFor == config) {
                cache[cacheKey] = result
                while (cache.size > CACHE_SIZE) cache.remove(cache.keys.first())
            }
        }
        return result
    }

    private companion object {
        const val CACHE_SIZE = 64
    }
}
