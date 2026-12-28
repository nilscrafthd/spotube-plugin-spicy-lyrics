# Changelog

## 0.1.3

- Tracks without a Spotify id (looked up by ISRC) no longer stop at the Apple Music sync: the plugin
  also searches for the Spotify release and uses its community sync if there is one.
- A key or proxy whose app Spicy Lyrics has not approved gets an error that says so.
- The settings page and README explain why only Apple Music lyrics may show up: Spicy Lyrics is
  moving community syncs to approved apps, which the plugin cannot change.

## 0.1.2

- Canvas videos: the plugin asks the community proxy for the track's Spotify Canvas (short looping
  video) and passes the URL to Spotube (`LyricsResponse.canvasUrl`). Spotube shows it behind the
  lyrics or in place of the cover, as picked in its lyrics options. New setting "Look up canvas
  videos" (on by default; only the community proxy or a proxy of your own answers it, the
  official API has none). A canvas that fails to load never affects the lyrics.
- A track without lyrics can still deliver a canvas.
- The proxy (`proxy/`) now looks canvases up itself with a server-side Spotify cookie, no extra
  service needed; setup notes for Plesk included.
- The API address may be plain `http://` for localhost and private-network addresses, for a
  proxy you run yourself.
- Needs a Spotube build with the canvas fields (see README); older builds ignore them.

## 0.1.1

- Fixed the settings page rendering unreadable in the plugin WebView (dark text on the dark
  background): the page now sets its own dark colors instead of relying on `color-scheme`.

## 0.1.0

- Word-synced, line-synced and static lyrics from the Spicy Lyrics developer API.
- Works without a key through the community proxy; optional own key and API address in the
  plugin settings (`CoreAPI.configure()`).
- Attribution (provider, uploader, maker, songwriters) passed on to Spotube.
- Misses return nothing and errors are reported; no fallback to other sources.
