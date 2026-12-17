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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigTest {

    @Test
    fun apiAddressMustBeHttpsWithoutCredentials() {
        assertEquals("https://api.spicylyrics.org", normalizeApiUrl(" https://api.spicylyrics.org/ "))
        assertEquals("https://proxy.example/v1base", normalizeApiUrl("https://proxy.example/v1base"))
        assertNull(normalizeApiUrl("http://api.spicylyrics.org"))
        // Plain http only for this machine or a private network.
        assertEquals("http://localhost:8080", normalizeApiUrl("http://localhost:8080/"))
        assertEquals("http://192.168.1.20:8080/api", normalizeApiUrl("HTTP://192.168.1.20:8080/api"))
        assertEquals("http://10.0.0.5", normalizeApiUrl("http://10.0.0.5"))
        assertEquals("http://127.0.0.1:9100", normalizeApiUrl("http://127.0.0.1:9100"))
        assertEquals("http://172.16.0.1", normalizeApiUrl("http://172.16.0.1"))
        assertNull(normalizeApiUrl("http://172.32.0.1"))
        assertNull(normalizeApiUrl("http://8.8.8.8"))
        assertNull(normalizeApiUrl("http://192.168.1.256"))
        assertNull(normalizeApiUrl("http://localhost.evil.example"))
        assertNull(normalizeApiUrl("http://192.168.1.1.evil.example"))
        assertNull(normalizeApiUrl("https://user@evil.example"))
        assertNull(normalizeApiUrl("https://evil.example?x=1"))
        assertNull(normalizeApiUrl("https://"))
        assertNull(normalizeApiUrl("javascript:alert(1)"))
    }

    @Test
    fun keysArePrintableAscii() {
        assertEquals("abc-123", normalizeApiKey("  abc-123 "))
        assertNull(normalizeApiKey("with space"))
        assertNull(normalizeApiKey("line\nbreak"))
        assertNull(normalizeApiKey(""))
    }

    @Test
    fun storeRoundTripsAndDefaultsAreNotStored() = runTest {
        val storage = FakeStorage()
        val store = SpicyLyricsConfigStore(storage)
        assertEquals(SpicyLyricsConfig(), store.load())
        store.save(SpicyLyricsConfig(apiUrl = "https://proxy.example", apiKey = "k1"))
        assertEquals(SpicyLyricsConfig("https://proxy.example", "k1"), store.load())
        store.save(SpicyLyricsConfig())
        assertTrue(storage.values.isEmpty())
        // Canvas is on by default; only turning it off is stored.
        store.save(SpicyLyricsConfig(canvas = false))
        assertFalse(store.load().canvas)
        store.save(SpicyLyricsConfig(canvas = true))
        assertTrue(storage.values.isEmpty())
    }

    @Test
    fun theCanvasChoiceComesFromThePageAndOlderPagesKeepIt() {
        val current = SpicyLyricsConfig(canvas = true)
        assertFalse(applySubmission(current, """{"apiUrl":"","apiKey":"","canvas":false}""")!!.canvas)
        assertTrue(applySubmission(SpicyLyricsConfig(canvas = false), """{"apiUrl":"","apiKey":"","canvas":true}""")!!.canvas)
        assertFalse(applySubmission(SpicyLyricsConfig(canvas = false), """{"apiUrl":"","apiKey":""}""")!!.canvas)
        assertTrue(applySubmission(SpicyLyricsConfig(canvas = false), """{"reset":true}""")!!.canvas)
        assertTrue("id=\"canvas\" type=\"checkbox\" checked" in configPageHtml(current))
        assertFalse("id=\"canvas\" type=\"checkbox\" checked" in configPageHtml(SpicyLyricsConfig(canvas = false)))
    }

    @Test
    fun submissionsKeepTheSavedKeyUnlessReplacedOrRemoved() {
        val current = SpicyLyricsConfig(apiKey = "saved")
        assertEquals("saved", applySubmission(current, """{"apiUrl":"","apiKey":""}""")!!.apiKey)
        assertEquals("new", applySubmission(current, """{"apiUrl":"","apiKey":"new"}""")!!.apiKey)
        assertNull(applySubmission(current, """{"apiUrl":"","apiKey":"","removeKey":true}""")!!.apiKey)
        assertEquals(SpicyLyricsConfig(), applySubmission(current, """{"reset":true}"""))
        // An invalid address keeps the old one; garbage is ignored.
        assertEquals(DEFAULT_PROXY_URL, applySubmission(current, """{"apiUrl":"http://x"}""")!!.apiUrl)
        assertNull(applySubmission(current, "not json"))
    }

    @Test
    fun theSettingsPageNeverContainsTheKeyAndEscapesTheAddress() {
        val html = configPageHtml(SpicyLyricsConfig(apiUrl = "https://a.example/\"><script>", apiKey = "secret-dummy"))
        assertFalse("secret-dummy" in html)
        assertFalse("\"><script>" in html)
        assertTrue("&quot;&gt;&lt;script&gt;" in html)
        assertTrue("A key is saved" in html)
    }
}
