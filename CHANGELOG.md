# Changelog

## 0.1.1

- Fixed the settings page rendering unreadable in the plugin WebView (dark text on the dark
  background): the page now sets its own dark colors instead of relying on `color-scheme`.

## 0.1.0

- Word-synced, line-synced and static lyrics from the Spicy Lyrics developer API.
- Works without a key through the community proxy; optional own key and API address in the
  plugin settings (`CoreAPI.configure()`).
- Attribution (provider, uploader, maker, songwriters) passed on to Spotube.
- Misses return nothing and errors are reported; no fallback to other sources.
