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

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpicyLyricsClientTest {

    @Test
    fun usesTheProxyWithoutAKey() = runTest {
        val http = FakeHttp { ok(LINE_LYRICS) }
        val lyrics = SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(canvas = false), track())
        assertEquals("Hello", lyrics!!.syncedLyrics!!.single().text)
        val request = http.requests.single()
        assertEquals("$DEFAULT_PROXY_URL/v1/lyrics/1QV6tiMFM6fSOKOGLMHYYg", request.url)
        assertFalse("Authorization" in request.headers)
    }

    @Test
    fun anOwnKeyGoesToTheOfficialApiNeverToTheProxy() = runTest {
        val http = FakeHttp { ok(LINE_LYRICS) }
        SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(apiKey = "dummy-key"), track())
        val request = http.requests.single()
        assertTrue(request.url.startsWith("$OFFICIAL_API_URL/"))
        assertEquals("Bearer dummy-key", request.headers["Authorization"])
    }

    @Test
    fun aMissIsNullAndFallsBackToNothing() = runTest {
        val http = FakeHttp { url ->
            if ("/v1/tracks/search" in url) ok("""{"Body":{"results":[{"id":"x","tier":"fuzzy"}]},"Status":200}""")
            else status(404)
        }
        assertNull(SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(canvas = false), track()))
        // Only Spicy Lyrics is asked: lyrics by id, then the search; a fuzzy match is not used.
        assertEquals(2, http.requests.size)
        assertTrue(http.requests.all { it.url.startsWith(DEFAULT_PROXY_URL) })
    }

    @Test
    fun searchEncodesTheQueryAndTrustsOnlyExactMatches() = runTest {
        val http = FakeHttp { url ->
            when {
                "/v1/tracks/search" in url -> ok("""{"Body":{"results":[{"id":"OTHERID","tier":"exact"}]},"Status":200}""")
                url.endsWith("/v1/lyrics/OTHERID") -> ok(LINE_LYRICS)
                else -> status(404)
            }
        }
        val lyrics = SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(), track(externalUri = "https://music.youtube.com/watch?v=1", id = "yt"))
        assertNotNull(lyrics)
        val search = http.requests.first { "/v1/tracks/search" in it.url }.url
        assertTrue("title=A%20Song%20%26%20More" in search, search)
        assertTrue("artist=Some%20Artist" in search, search)
        assertTrue("duration=200.5" in search, search)
    }

    private val appleLyrics = LINE_LYRICS.replace("spicy_lyrics", "apple_music").replace("Hello", "Apple")
    private val isrcTrack = track(id = "yt", externalUri = "https://music.youtube.com/watch?v=1", isrc = "USUM70824409")

    private fun isrcHttp(search: org.spotube.plugin_interfaces.host_apis.HttpResponse, other: String = LINE_LYRICS) = FakeHttp { url ->
        when {
            "/v1/tracks/search" in url -> search
            url.endsWith("/v1/lyrics/USUM70824409") -> ok(appleLyrics)
            else -> ok(other)
        }
    }

    private suspend fun textFor(http: FakeHttp) =
        SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(), isrcTrack)!!.syncedLyrics!!.single().text

    @Test
    fun anIsrcThatOnlyFindsAppleMusicLooksForTheCommunitySync() = runTest {
        val exact = ok("""{"Body":{"results":[{"id":"OTHERID","tier":"exact"}]},"Status":200}""")
        assertEquals("Hello", textFor(isrcHttp(exact)))
        // Another Apple Music sync is no gain, and a failed or fuzzy search keeps what was found.
        assertEquals("Apple", textFor(isrcHttp(exact, other = appleLyrics.replace("Apple", "Other"))))
        assertEquals("Apple", textFor(isrcHttp(status(429))))
        assertEquals("Apple", textFor(isrcHttp(ok("""{"Body":{"results":[{"id":"OTHERID","tier":"likely"}]},"Status":200}"""))))
    }

    @Test
    fun aSpotifyIdIsNotSearchedAgain() = runTest {
        val http = FakeHttp { ok(appleLyrics) }
        SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(canvas = false), track())
        assertEquals(1, http.requests.size)
    }

    @Test
    fun anUnapprovedAppIsNamedAsTheReason() = runTest {
        for (code in listOf("approved_only", "sdk_only")) {
            val http = FakeHttp { ok("""{"Body":{"error":"$code"},"Status":403}""").copy(statusCode = 403) }
            for (config in listOf(SpicyLyricsConfig(canvas = false), SpicyLyricsConfig(apiKey = "dummy-key"))) {
                val e = assertFailsWith<SpicyLyricsException> { SpicyLyricsClient(http).lyricsFor(config, track()) }
                assertTrue("not approved" in e.message!!, e.message)
            }
        }
    }

    @Test
    fun errorsAreShownNotHidden() = runTest {
        for ((code, text) in listOf(429 to "rate limit", 500 to "HTTP 500", 401 to "refused")) {
            val e = assertFailsWith<SpicyLyricsException> {
                SpicyLyricsClient(FakeHttp { status(code) }).lyricsFor(SpicyLyricsConfig(), track())
            }
            assertTrue(text in e.message!!, e.message)
        }
        val down = FakeHttp { throw IllegalStateException("offline") }
        assertFailsWith<SpicyLyricsException> { SpicyLyricsClient(down).lyricsFor(SpicyLyricsConfig(), track()) }
    }

    @Test
    fun cachesPerTrackButNotErrors() = runTest {
        var fail = true
        val http = FakeHttp { if (fail) status(503) else ok(LINE_LYRICS) }
        val storage = FakeStorage()
        storage.putString(KEY_CANVAS, "0")
        val api = RealLyricsAPI(SpicyLyricsClient(http), SpicyLyricsConfigStore(storage))
        assertFailsWith<SpicyLyricsException> { api.getLyrics(track()) }
        fail = false
        assertNotNull(api.getLyrics(track()))
        assertNotNull(api.getLyrics(track()))
        assertEquals(2, http.requests.size) // the error was retried, the hit was cached

        // Changing the settings drops the cache.
        storage.putString(KEY_API_KEY, "dummy-key")
        api.getLyrics(track())
        assertEquals(3, http.requests.size)
        assertTrue(http.requests.last().url.startsWith(OFFICIAL_API_URL))
    }

    private val canvasJson = """{"canvasUrl":"https://canvaz.scdn.co/upload/licensor/x/video/y.cnvs.mp4"}"""

    @Test
    fun theCanvasUrlIsAddedToTheLyrics() = runTest {
        val http = FakeHttp { url -> if ("/v1/canvas/" in url) ok(canvasJson) else ok(LINE_LYRICS) }
        val lyrics = SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(), track())!!
        assertEquals("https://canvaz.scdn.co/upload/licensor/x/video/y.cnvs.mp4", lyrics.canvasUrl)
        assertEquals("Hello", lyrics.syncedLyrics!!.single().text)
        assertTrue(http.requests.any { it.url == "$DEFAULT_PROXY_URL/v1/canvas/1QV6tiMFM6fSOKOGLMHYYg" })
    }

    @Test
    fun aTrackWithoutLyricsCanStillCarryACanvas() = runTest {
        val http = FakeHttp { url -> if ("/v1/canvas/" in url) ok(canvasJson) else status(404) }
        val lyrics = SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(), track())!!
        assertNotNull(lyrics.canvasUrl)
        assertNull(lyrics.syncedLyrics)
        assertNull(lyrics.plainLyrics)
    }

    @Test
    fun aBrokenCanvasNeverBreaksTheLyrics() = runTest {
        for (canvas in listOf(status(500), status(429), status(404), ok("not json"), ok("""{"canvasUrl":"http://insecure.example/a.mp4"}"""))) {
            val http = FakeHttp { url -> if ("/v1/canvas/" in url) canvas else ok(LINE_LYRICS) }
            val lyrics = SpicyLyricsClient(http).lyricsFor(SpicyLyricsConfig(), track())!!
            assertNull(lyrics.canvasUrl)
            assertEquals("Hello", lyrics.syncedLyrics!!.single().text)
        }
    }

    @Test
    fun theCanvasIsOnlyAskedWhenWantedAndPossible() = runTest {
        fun canvasRequests(config: SpicyLyricsConfig, t: org.spotube.plugin_interfaces.plugin_apis.metadata.track.MetadataTrack): Int {
            val http = FakeHttp { ok(LINE_LYRICS) }
            kotlinx.coroutines.test.runTest { SpicyLyricsClient(http).lyricsFor(config, t) }
            return http.requests.count { "/v1/canvas/" in it.url }
        }
        assertEquals(1, canvasRequests(SpicyLyricsConfig(), track()))
        assertEquals(0, canvasRequests(SpicyLyricsConfig(canvas = false), track()))
        // The official API has no canvas route.
        assertEquals(0, canvasRequests(SpicyLyricsConfig(apiKey = "dummy-key"), track()))
        // Not a Spotify track: nothing to look up.
        assertEquals(0, canvasRequests(SpicyLyricsConfig(), track(id = "yt", externalUri = "https://music.youtube.com/watch?v=1")))
    }

    @Test
    fun encodesPathAndQueryComponents() {
        assertEquals("a%2Fb%3F%23%C3%A4%20~", encodeComponent("a/b?#ä ~"))
    }
}
