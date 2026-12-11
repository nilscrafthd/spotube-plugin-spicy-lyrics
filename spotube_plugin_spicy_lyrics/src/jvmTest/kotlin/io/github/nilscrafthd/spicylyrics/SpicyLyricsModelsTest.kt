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

import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpicyLyricsModelsTest {

    // Shape from https://developers.spicylyrics.org/docs (dummy text and people).
    private val syllableJson = """
        {
          "Body": {
            "Type": "Syllable",
            "id": "1QV6tiMFM6fSOKOGLMHYYg",
            "ids": { "spotify": "1QV6tiMFM6fSOKOGLMHYYg" },
            "source": "spicy_lyrics",
            "SongWriters": ["Writer One", "Writer Two"],
            "UploadAttribution": {
              "Uploader": { "id": "1", "username": "uploader", "url": "https://spicylyrics.org/uid/1" },
              "Maker": { "id": "2", "username": "maker", "url": "https://spicylyrics.org/uid/2" }
            },
            "StartTime": 0.4,
            "EndTime": 4.0,
            "Content": [
              {
                "Type": "Vocal",
                "OppositeAligned": false,
                "Lead": {
                  "StartTime": 0.412, "EndTime": 1.322,
                  "Syllables": [
                    { "Text": "Lyr", "StartTime": 0.412, "EndTime": 0.596, "IsPartOfWord": true },
                    { "Text": "ics", "StartTime": 0.596, "EndTime": 0.8, "IsPartOfWord": false },
                    { "Text": "keep", "StartTime": 1.051, "EndTime": 1.322, "IsPartOfWord": false }
                  ]
                },
                "Background": [
                  { "StartTime": 1.4, "EndTime": 1.9,
                    "Syllables": [ { "Text": "ooh", "StartTime": 1.4, "EndTime": 1.9, "IsPartOfWord": false } ] }
                ]
              },
              {
                "Type": "Vocal",
                "OppositeAligned": true,
                "Lead": {
                  "StartTime": 2.0, "EndTime": 3.0,
                  "Syllables": [ { "Text": "time", "StartTime": 2.0, "EndTime": 3.0, "IsPartOfWord": false } ]
                }
              }
            ]
          },
          "Status": 200,
          "Type": "object"
        }
    """.trimIndent()

    @Test
    fun mapsSyllableLyrics() {
        val body = spicyJson.decodeFromString<SpicyEnvelope<SpicyLyricsBody>>(syllableJson).body!!
        val response = body.toLyricsResponse()
        val lines = response.syncedLyrics!!
        assertEquals(2, lines.size)

        val first = lines[0]
        assertEquals("Lyrics keep", first.text)
        assertEquals(412, first.time)
        assertEquals(1_900, first.endTime) // widened to cover the background vocal
        assertEquals(listOf(true, false, false), first.syllables!!.map { it.isPartOfWord })
        assertEquals("ooh", first.backgroundSyllables!!.single().text)
        assertTrue(lines[1].oppositeAligned)

        assertEquals(listOf("Writer One", "Writer Two"), response.songwriters)
        val credit = response.attribution!!
        assertEquals("Spicy Lyrics", credit.provider)
        assertEquals("https://spicylyrics.org", credit.url)
        val (uploader, maker) = credit.contributors!!
        assertEquals("uploader", uploader.name)
        assertEquals(ROLE_UPLOADER, uploader.role)
        assertEquals("https://spicylyrics.org/uid/2", maker.url)
        assertEquals(ROLE_MAKER, maker.role)
    }

    @Test
    fun appleMusicAnswersCreditOnlyTheProvider() {
        val json = """{"Body":{"Type":"Line","source":"apple_music","Content":[
            {"Type":"Vocal","Text":"Hello","StartTime":1.5,"EndTime":2.0,"TransliteratedText":"Haro"}]},"Status":200,"Type":"object"}"""
        val response = spicyJson.decodeFromString<SpicyEnvelope<SpicyLyricsBody>>(json).body!!.toLyricsResponse()
        val line = response.syncedLyrics!!.single()
        assertEquals(1_500, line.time)
        assertNull(line.syllables)
        assertEquals("Haro", line.romanizedText)
        assertEquals("Apple Music", response.attribution!!.provider)
        assertNull(response.attribution!!.contributors)
        assertNull(response.attribution!!.url)
    }

    @Test
    fun unknownSourceIsNotAttributedToAnyone() {
        val json = """{"Body":{"Type":"Static","source":"unknown","Lines":[{"Text":"a"},{"Text":"b"}]},"Status":200,"Type":"object"}"""
        val response = spicyJson.decodeFromString<SpicyEnvelope<SpicyLyricsBody>>(json).body!!.toLyricsResponse()
        assertNull(response.syncedLyrics)
        assertEquals("a\nb", response.plainLyrics)
        assertEquals("", response.attribution!!.provider)
    }

    @Test
    fun findsSpotifyIdsAndIsrcs() {
        val id = "1QV6tiMFM6fSOKOGLMHYYg"
        assertEquals(id, spotifyTrackIdOf("x", "spotify:track:$id"))
        assertEquals(id, spotifyTrackIdOf("x", "https://open.spotify.com/intl-de/track/$id?si=abc"))
        assertEquals(id, spotifyTrackIdOf(id, null))
        // A 22-char id from another service is not mistaken for a Spotify id.
        assertNull(spotifyTrackIdOf(id, "https://music.youtube.com/watch?v=abc"))
        assertEquals("USUM70824409", normalizedIsrc("us-um7-08-24409"))
        assertNull(normalizedIsrc("not an isrc"))
    }
}
