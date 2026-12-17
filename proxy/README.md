# Community proxy

PHP (7.4+/8.x) proxy in front of the Spicy Lyrics API, as used by the plugin's default address.
Point the domain's document root at `public/`; put a `config.php` next to `src/` (outside the
web root) that returns an array:

| Key | Default | |
|---|---|---|
| `secret_key` | none (required) | Spicy Lyrics server key (or env `SPICY_LYRICS_SECRET_KEY`) |
| `client_tokens` | `[]` | Optional shared bearer tokens; empty = open proxy |
| `rate_limit` / `rate_window` | `60` / `60` | Requests per address and window (seconds); the canvas route shares it |
| `cache_ttl`, `cache_ttl_not_found` | `21600`, `3600` | Lyrics cache (seconds) |
| `hash_salt` | `''` | Salt for the stored address hashes |
| `path_prefix` | `''` | Strip this prefix from request paths |
| `canvas_upstream` | none | Base URL of a Spotify-Canvas-API instance, e.g. `https://canvas.example`. Without it `/v1/canvas/{id}` answers 404 `canvas_disabled` |
| `canvas_path` | `/api/canvas?trackId=` | Path + query up to the track id |
| `canvas_ttl`, `canvas_ttl_not_found` | `86400`, `3600` | Canvas cache (seconds) |

`/v1/canvas/{22-char Spotify track id}` answers `{"canvasUrl":"https://canvaz.scdn.co/..."}` or 404.
Only https URLs on `scdn.co` are passed on, and the Spicy Lyrics key is never sent to the canvas
upstream. Spotify-Canvas-API needs an `sp_dc` cookie on its own server; keep that secret there.
