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

import org.spotube.plugin_interfaces.host_apis.PersistedStorageAPI

/**
 * Community proxy in front of the Spicy Lyrics API. It holds a server key, so the plugin works
 * without a key of the user's own, and serves the same `/v1/lyrics` and `/v1/tracks/search` paths
 * without authentication (per-address rate limit, responses cached).
 */
const val DEFAULT_PROXY_URL = "https://spotube.netherite-host.de"

/** The official Spicy Lyrics developer API (https://developers.spicylyrics.org). */
const val OFFICIAL_API_URL = "https://api.spicylyrics.org"

internal const val KEY_API_URL = "api_url"
internal const val KEY_API_KEY = "api_key"
internal const val KEY_CANVAS = "canvas"

/**
 * User settings of the plugin.
 *
 * @property apiUrl base URL: the proxy, the official API, or a proxy of the user's own.
 * @property apiKey the user's own developer key, or null. Sent only as a bearer header over
 * https, never logged, never shown again in the settings page.
 * @property canvas also look up the track's canvas video (one extra request per track) so
 * Spotube can show it behind the lyrics or as the cover. Only the community proxy and
 * proxies of the same kind answer it; the official API has no canvas, so nothing is asked there.
 */
data class SpicyLyricsConfig(
    val apiUrl: String = DEFAULT_PROXY_URL,
    val apiKey: String? = null,
    val canvas: Boolean = true,
) {
    /**
     * Where requests go. A key is never sent to the community proxy: with a key and the default
     * address, the official API is used instead.
     */
    val effectiveUrl: String
        get() = if (apiKey != null && apiUrl == DEFAULT_PROXY_URL) OFFICIAL_API_URL else apiUrl
}

/**
 * [url] trimmed and without a trailing slash, if it can be an API base: a host, no credentials,
 * https. Plain http is accepted only for a proxy on this machine or in a private network
 * ([isLocalHost]), e.g. `http://localhost:8080` or `http://192.168.1.20:8080`.
 */
fun normalizeApiUrl(url: String): String? {
    val trimmed = url.trim().trimEnd('/')
    val scheme = when {
        trimmed.startsWith("https://", ignoreCase = true) -> "https://"
        trimmed.startsWith("http://", ignoreCase = true) -> "http://"
        else -> return null
    }
    val rest = trimmed.substring(scheme.length)
    if (rest.any { it.isWhitespace() || it == '@' || it == '?' || it == '#' || it == '\\' }) return null
    val host = rest.substringBefore('/').substringBefore(':')
    if (host.isEmpty() || !host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) return null
    if (scheme == "http://" && !isLocalHost(host)) return null
    return scheme + rest
}

/** `localhost`, loopback and private-network IPv4 addresses (10/8, 172.16/12, 192.168/16). */
fun isLocalHost(host: String): Boolean {
    val h = host.lowercase()
    if (h == "localhost" || h.endsWith(".localhost")) return true
    val parts = h.split('.')
    if (parts.size != 4) return false
    val n = parts.map { p -> p.toIntOrNull()?.takeIf { it in 0..255 && p.length <= 3 } ?: return false }
    return n[0] == 127 || n[0] == 10 || (n[0] == 192 && n[1] == 168) || (n[0] == 172 && n[1] in 16..31)
}

/** A key as the API expects it: printable ASCII without spaces, at most 256 characters. */
fun normalizeApiKey(key: String): String? =
    key.trim().takeIf { k -> k.isNotEmpty() && k.length <= 256 && k.all { it.code in 0x21..0x7e } }

/** Reads and writes [SpicyLyricsConfig] through the host's per-plugin storage. */
class SpicyLyricsConfigStore(private val storage: PersistedStorageAPI) {
    suspend fun load(): SpicyLyricsConfig = SpicyLyricsConfig(
        apiUrl = storage.getString(KEY_API_URL)?.let(::normalizeApiUrl) ?: DEFAULT_PROXY_URL,
        apiKey = storage.getString(KEY_API_KEY)?.let(::normalizeApiKey),
        canvas = storage.getString(KEY_CANVAS) != "0",
    )

    suspend fun save(config: SpicyLyricsConfig) {
        if (config.apiUrl == DEFAULT_PROXY_URL) storage.remove(KEY_API_URL)
        else storage.putString(KEY_API_URL, config.apiUrl)
        val key = config.apiKey
        if (key == null) storage.remove(KEY_API_KEY) else storage.putString(KEY_API_KEY, key)
        if (config.canvas) storage.remove(KEY_CANVAS) else storage.putString(KEY_CANVAS, "0")
    }
}
