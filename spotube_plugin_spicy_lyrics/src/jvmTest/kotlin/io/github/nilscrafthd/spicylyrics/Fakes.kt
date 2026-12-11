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

import org.spotube.plugin_interfaces.host_apis.HttpClientAPI
import org.spotube.plugin_interfaces.host_apis.HttpMethod
import org.spotube.plugin_interfaces.host_apis.HttpResponse
import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI
import org.spotube.plugin_interfaces.plugin_apis.metadata.artist.MetadataArtist
import org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack

internal class FakeStorage : PersistedStorageAPI {
    val values = mutableMapOf<String, String>()
    override suspend fun putString(key: String, value: String) { values[key] = value }
    override suspend fun getString(key: String): String? = values[key]
    override suspend fun remove(key: String) { values.remove(key) }
    override suspend fun getKeys(): List<String> = values.keys.toList()
}

internal data class Recorded(val url: String, val headers: Map<String, String>)

/** Answers by URL prefix; records every request. */
internal class FakeHttp(private val routes: (String) -> HttpResponse) : HttpClientAPI {
    val requests = mutableListOf<Recorded>()
    override suspend fun request(
        method: HttpMethod,
        url: String,
        requestHeaders: Map<String, String>?,
        body: String?
    ): HttpResponse {
        requests += Recorded(url, requestHeaders.orEmpty())
        return routes(url)
    }
}

internal fun ok(body: String) = HttpResponse(200, emptyMap(), body)
internal fun status(code: Int) = HttpResponse(code, emptyMap(), "")

internal fun track(
    id: String = "1QV6tiMFM6fSOKOGLMHYYg",
    externalUri: String? = "spotify:track:1QV6tiMFM6fSOKOGLMHYYg",
    isrc: String? = null,
    title: String = "A Song & More",
) = MetadataTrack(
    id = id,
    title = title,
    durationMs = 200_500,
    trackNumber = null,
    discNumber = null,
    artists = listOf(MetadataArtist.Basic(id = "a", name = "Some Artist", thumbnails = emptyList(), externalUri = null)),
    album = null,
    thumbnails = null,
    explicit = null,
    popularity = null,
    isrcCode = isrc,
    externalUri = externalUri,
)

internal const val LINE_LYRICS = """{"Body":{"Type":"Line","source":"spicy_lyrics","Content":[
    {"Type":"Vocal","Text":"Hello","StartTime":1.0,"EndTime":2.0}]},"Status":200}"""
