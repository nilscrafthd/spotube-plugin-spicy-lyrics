# Community proxy

PHP proxy in front of the Spicy Lyrics API, as used by the plugin's default address. It also
looks up Spotify Canvas videos itself (`/v1/canvas/{id}`), so one small PHP app does everything.

Needs **PHP 8.0 or newer** with the `curl` and `json` extensions (Plesk: both are on by default).

## Set up on Plesk

1. Domain → *PHP Settings*: pick PHP 8.x (FPM served by Apache).
2. Upload `public/` and `src/` next to each other into the domain's root folder (so you have
   `<root>/public`, `<root>/src`), and set the domain's *Document root* to `<root>/public`.
   `public/.htaccess` sends every request to `index.php`.
3. Create `<root>/config.php` (outside the web root, `chmod 600`), see below.
4. Make `<root>/var/` writable for the domain's PHP user (it is created on the first request;
   it holds the cache, rate-limit counters and the Spotify token).
5. Check: `curl https://your.domain/health` → `{"ok":true}`, then
   `curl https://your.domain/v1/canvas/<22-character Spotify track id>`.

After changing `config.php`, reload PHP-FPM (Plesk: *PHP Settings* → *OK*, or restart PHP-FPM),
PHP caches the file.

## config.php

```php
<?php
return [
    'secret_key'     => 'YOUR_SPICY_LYRICS_KEY',   // required for lyrics
    'canvas_sp_dc'   => 'YOUR_SPOTIFY_SP_DC',      // optional: turns the canvas route on
    // 'rate_limit' => 60, 'hash_salt' => 'some random string',
];
```

| Key | Default | |
|---|---|---|
| `secret_key` | none (required) | Spicy Lyrics server key (or env `SPICY_LYRICS_SECRET_KEY`) |
| `canvas_sp_dc` | none | `sp_dc` cookie of a Spotify account (or env `SPOTIFY_SP_DC`). Without it, and without `canvas_upstream`, `/v1/canvas/*` answers 404 `canvas_disabled` |
| `canvas_upstream` | none | Instead of the built-in client: base URL of a separate [Spotify-Canvas-API](https://github.com/Paxsenix0/Spotify-Canvas-API); `canvas_path` (default `/api/canvas?trackId=`) is appended |
| `canvas_ttl`, `canvas_ttl_not_found` | `86400`, `3600` | Canvas cache (seconds) |
| `client_tokens` | `[]` | Optional shared bearer tokens; empty = open proxy |
| `rate_limit` / `rate_window` | `60` / `60` | Requests per address and window (seconds), shared by all routes |
| `cache_ttl`, `cache_ttl_not_found` | `21600`, `3600` | Lyrics cache (seconds) |
| `hash_salt` | `''` | Salt for the stored address hashes |
| `path_prefix` | `''` | Strip this prefix from request paths |
| `upstream` | `https://api.spicylyrics.org` | Spicy Lyrics API base (https; http only for localhost) |

## Only Apple Music lyrics?

The proxy passes on what the API answers for `secret_key`. Spicy Lyrics gives community syncs to
approved apps only ([details](https://developers.spicylyrics.org/docs/moving-to-the-sdk)); ask
hi@spicylyrics.org to approve yours as a Server app. After that, delete `var/cache/` once, or the old
answers stay until `cache_ttl` runs out.

Read the [Terms](https://developers.spicylyrics.org/terms) before running a proxy: a key may serve
the users of your own application, but not an endpoint that others can call. `client_tokens`
restricts who gets in.

## Canvas

`/v1/canvas/{22-character Spotify track id}` answers `{"canvasUrl":"https://canvaz.scdn.co/..."}`
or 404 `no_canvas`; 502 `upstream_unavailable` when Spotify could not be asked (nothing cached,
details in the PHP error log without the cookie).

- The built-in client (`src/SpotifyCanvas.php`) gets a web-player token with the cookie and asks
  Spotify's canvas cache, following Paxsenix0's Spotify-Canvas-API (GPL-3.0). It uses undocumented
  endpoints, which can change at any time, and may conflict with Spotify's terms of use: use a
  separate account and your own risk.
- Where to get `sp_dc`: log in at open.spotify.com, browser developer tools → Storage/Cookies →
  `sp_dc`. It is a login for that account: keep it only in `config.php` (or the environment),
  never in a repository or a chat. Signing out of all devices invalidates it; the proxy then
  answers 502 until you put in a new one.
- Only https URLs on `scdn.co` are passed on. The cookie only ever goes to Spotify, the Spicy
  Lyrics key never does.
- The 6-digit login code Spotify checks rotates its secret every few days; the proxy reads the
  current list from [xyloflake/spot-secrets-go](https://github.com/xyloflake/spot-secrets-go)
  once an hour and keeps the last good copy.

## Use it from the plugin, or your own

The plugin's default address is the community proxy. To use your own instance, enter its address in
the plugin settings (Spotube → Plugins → Spicy Lyrics → Configure): `https://…`, or plain `http://`
for `localhost` and private-network addresses such as `http://192.168.1.20:8080`.

## Test

`tests/smoke.sh` runs the proxy against mock servers (no real keys) and checks both canvas modes,
caching, token refresh and that the cookie never reaches the log. Needs `php` and `python3`.
