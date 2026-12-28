# Spicy Lyrics for Spotube

A [Spotube](https://github.com/team-spotube/spotube) lyrics plugin that fetches word-synced lyrics
from the [Spicy Lyrics developer API](https://developers.spicylyrics.org): community syncs with
per-syllable timing, background vocals and duet sides, plus Apple Music syncs. Line-synced and
static lyrics are returned when that is all the API has.

Spotube shows word-synced lyrics in its animated lyrics view. This plugin only provides the data.

Not affiliated with Spicy Lyrics. Lyrics and syncs belong to their authors; the plugin passes on
the attribution the API returns (provider, uploader, maker, songwriters) and Spotube shows it
below the lyrics.

## Status

Needs a Spotube build with syllable timing in the plugin API
([team-spotube/spotube#3303](https://github.com/team-spotube/spotube/pull/3303), plugin API 0.3.0).
Until a `plugin_interfaces` release with those fields is on Maven Central, the plugin is built
against a Spotube checkout (see below).

## Settings

Spotube → Plugins → Spicy Lyrics → Configure:

| Setting | Default | |
|---|---|---|
| API address | `https://spotube.netherite-host.de` | Community proxy in front of the API that holds a server key, so no key of your own is needed. Rate limited per address, responses cached for a day. |
| Own API key | none | Your key from developers.spicylyrics.org. With a key, requests go to `https://api.spicylyrics.org` (or another https address you enter), never to the community proxy. |

The key is stored in Spotube's per-plugin storage, sent only as a `Bearer` header over https and
never shown again in the settings page. "Reset to defaults" removes both settings.

## Only Apple Music lyrics?

The API picks the source itself (community sync first, then Apple Music); the plugin cannot ask for
one. If every song comes from Apple Music, the app behind the key is probably not approved: Spicy
Lyrics is [moving to approved apps](https://developers.spicylyrics.org/docs/moving-to-the-sdk), and
others get no community lyrics. Check your app in the dashboard and write to hi@spicylyrics.org. The
same applies to the key of a proxy.

## Canvas videos

With "Look up canvas videos" on, the plugin also asks `GET /v1/canvas/{spotifyTrackId}` on the
configured address. This route is not part of the Spicy Lyrics API: the community proxy answers it
(source and setup in [`proxy/`](proxy/)), the official API has none and is skipped. The proxy
looks the canvas up at Spotify with an account cookie that only lives on the server; users enter
nothing. Spotube plays the video only if you choose "Background" or "Cover" under Lyrics options →
Canvas video (off by default). This relies on undocumented Spotify endpoints and may conflict with
Spotify's terms; the person running the proxy does so at their own risk.

You can run the proxy yourself and enter its address in the plugin settings (https, or http for
localhost and private-network addresses).

## Behaviour

- Lookup order: Spotify track id, then ISRC, then a search by title, artist, album and duration;
  only an `exact` search match is used. If an ISRC only finds an Apple Music sync, the search is
  tried as well, since the community sync may belong to another release.
- No lyrics: the plugin returns nothing. It does not fall back to another source.
- Errors (rate limit, refused key, server or network error) are reported to Spotube, which shows
  the message instead of the lyrics.
- Results are cached per track for the session; errors are not cached.

## Build

Requirements: JDK 21, a Spotube checkout that contains the PR above next to this repository.

```bash
./gradlew -PspotubeCheckout=../spotube :spotube_plugin_spicy_lyrics:jvmTest
./gradlew -PspotubeCheckout=../spotube :spotube_plugin_spicy_lyrics:packageProductionPlugin
```

The plugin is written to `spotube_plugin_spicy_lyrics/build/distributions/plugin-production.smplug`
and installed from Spotube's plugin page.

**Release builds must run with the C locale** (`LC_ALL=C.UTF-8 ./gradlew --stop`, then the same
variable on the build). The Zipline plugin compiles the JavaScript to QuickJS bytecode with the
C library's number parser; under a German (or any decimal-comma) locale number literals such as
`9.007199254740991E15` are baked in as `9`, and the finished plugin fails on every Long with
"... can't be deserialized to Long due to a potential precision loss".

The Spotube Gradle plugin (0.3.0) has no `configurable` option yet, so the build adds
`"configurable": true` to the generated `plugin.json`.

## License

AGPL-3.0-or-later. The lyrics view in Spotube that renders these lyrics is modelled on
[Spicy Lyrics](https://github.com/Spikerko/spicy-lyrics) (AGPL-3.0).
