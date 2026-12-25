<?php
/**
 * Spicy Lyrics proxy for Spotube.
 *
 * Mirrors the two read-only endpoints the app uses:
 *   GET /v1/lyrics/{spotifyId|isrc|appleId}
 *   GET /v1/tracks/search?title=&artist=&album=&duration=   (or ?q=)
 *
 * And one extra, not part of the Spicy Lyrics API:
 *   GET /v1/canvas/{spotifyTrackId}   ->  {"canvasUrl":"https://canvaz.scdn.co/..."}
 * The track's Spotify Canvas (short looping video), looked up at a Spotify-Canvas-API
 * itself (SpotifyCanvas.php) with a Spotify session cookie, "canvas_sp_dc" in config.php (or env
 * SPOTIFY_SP_DC). Alternatively "canvas_upstream" can point at a separate Spotify-Canvas-API
 * instance (https://github.com/Paxsenix0/Spotify-Canvas-API). With neither the route answers
 * 404 "canvas_disabled". The Spicy Lyrics secret key is never sent to either, and the cookie
 * only ever goes to Spotify.
 *
 * The Spicy Lyrics secret key stays on this server. Clients may be asked for a
 * shared access token (sent as "Authorization: Bearer <token>"), and each client
 * address gets a request budget. Answers are cached on disk to spare the
 * upstream limit.
 */

declare(strict_types=1);

require_once __DIR__ . '/SpotifyCanvas.php';

final class SpicyProxy
{
    private const UPSTREAM_DEFAULT = 'https://api.spicylyrics.org';
    private const MAX_PARAM_LENGTH = 200;

    /** @var array<string, mixed> */
    private array $config;

    /** @param array<string, mixed> $config */
    public function __construct(array $config)
    {
        $this->config = $config;
    }

    public function handle(): void
    {
        header('Content-Type: application/json; charset=utf-8');
        header('X-Content-Type-Options: nosniff');
        header('Cache-Control: no-store');

        if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'GET') {
            header('Allow: GET');
            $this->error(405, 'method_not_allowed');
            return;
        }

        $secret = (string) ($this->config['secret_key'] ?? '');
        if ($secret === '') {
            $this->error(503, 'not_configured');
            return;
        }

        if (!$this->clientTokenValid()) {
            header('WWW-Authenticate: Bearer');
            $this->error(401, 'unauthorized');
            return;
        }

        $path = (string) parse_url((string) ($_SERVER['REQUEST_URI'] ?? '/'), PHP_URL_PATH);
        $prefix = rtrim((string) ($this->config['path_prefix'] ?? ''), '/');
        if ($prefix !== '' && str_starts_with($path, $prefix)) {
            $path = substr($path, strlen($prefix));
        }

        if ($path === '/health') {
            echo '{"ok":true}';
            return;
        }

        if (preg_match('#^/v1/canvas/([A-Za-z0-9]{22})$#', $path, $m) === 1) {
            $this->handleCanvas($m[1]);
            return;
        }

        $upstreamPath = $this->routeToUpstream($path);
        if ($upstreamPath === null) {
            $this->error(404, 'not_found');
            return;
        }

        $retryAfter = $this->rateLimit();
        if ($retryAfter > 0) {
            header('Retry-After: ' . $retryAfter);
            $this->error(429, 'rate_limited');
            return;
        }

        $cacheKey = hash('sha256', $upstreamPath);
        $cached = $this->cacheGet($cacheKey);
        if ($cached !== null) {
            http_response_code($cached['status']);
            header('X-Proxy-Cache: HIT');
            echo $cached['body'];
            return;
        }

        [$status, $body, $headers] = $this->fetchUpstream($upstreamPath, $secret);
        if ($status === 0) {
            $this->error(502, 'upstream_unavailable');
            return;
        }

        if (isset($headers['retry-after'])) {
            header('Retry-After: ' . (int) $headers['retry-after']);
        }

        // Only well-formed JSON leaves this server.
        if (json_decode($body) === null && json_last_error() !== JSON_ERROR_NONE) {
            $this->error(502, 'upstream_invalid');
            return;
        }

        if ($status === 200) {
            $this->cachePut($cacheKey, $status, $body, (int) ($this->config['cache_ttl'] ?? 21600));
        } elseif ($status === 404) {
            $this->cachePut($cacheKey, $status, $body, (int) ($this->config['cache_ttl_not_found'] ?? 3600));
        }

        http_response_code($status);
        header('X-Proxy-Cache: MISS');
        echo $body;
    }

    /**
     * GET /v1/canvas/{trackId}: the canvas video URL of a track, or 404.
     * Answers (also "no canvas") are cached, so each track costs the upstream one call a day.
     */
    private function handleCanvas(string $trackId): void
    {
        $base = rtrim((string) ($this->config['canvas_upstream'] ?? ''), '/');
        $envDc = getenv('SPOTIFY_SP_DC');
        $spDc = trim((string) ($this->config['canvas_sp_dc'] ?? (is_string($envDc) ? $envDc : '')));
        if ($base === '' && $spDc === '') {
            $this->error(404, 'canvas_disabled');
            return;
        }

        $retryAfter = $this->rateLimit();
        if ($retryAfter > 0) {
            header('Retry-After: ' . $retryAfter);
            $this->error(429, 'rate_limited');
            return;
        }

        $cacheKey = hash('sha256', 'canvas|' . $trackId);
        $cached = $this->cacheGet($cacheKey);
        if ($cached !== null) {
            http_response_code($cached['status']);
            header('X-Proxy-Cache: HIT');
            echo $cached['body'];
            return;
        }

        if ($base !== '') {
            $template = (string) ($this->config['canvas_path'] ?? '/api/canvas?trackId=');
            [$status, $body] = $this->fetchPublic($base . $template . rawurlencode($trackId));
            if ($status === 0 || $status >= 500 || $status === 429) {
                // Upstream trouble is not "no canvas": do not cache it.
                $this->error(502, 'upstream_unavailable');
                return;
            }
            $canvasUrl = $status === 200 ? $this->canvasUrlFrom($body) : null;
        } else {
            try {
                $canvas = new SpotifyCanvas($spDc, (string) $this->config['data_dir'], $this->config);
                $found = $canvas->urlFor($trackId);
            } catch (SpotifyCanvasException $e) {
                // Never the cookie: only what went wrong, for the server log.
                error_log('spicy-proxy canvas: ' . $e->getMessage());
                $this->error(502, 'upstream_unavailable');
                return;
            }
            $canvasUrl = $found !== null ? $this->validCanvasUrl($found) : null;
        }

        if ($canvasUrl === null) {
            $out = json_encode(['error' => ['code' => 'no_canvas']]);
            $this->cachePut($cacheKey, 404, (string) $out, (int) ($this->config['canvas_ttl_not_found'] ?? 3600));
            http_response_code(404);
            header('X-Proxy-Cache: MISS');
            echo $out;
            return;
        }

        $out = (string) json_encode(['canvasUrl' => $canvasUrl], JSON_UNESCAPED_SLASHES);
        $this->cachePut($cacheKey, 200, $out, (int) ($this->config['canvas_ttl'] ?? 86400));
        header('X-Proxy-Cache: MISS');
        echo $out;
    }

    /**
     * The first canvas URL in a Spotify-Canvas-API answer, only if it is an https URL on
     * Spotify's canvas CDN (scdn.co): the app plays whatever URL it is handed.
     */
    private function canvasUrlFrom(string $body): ?string
    {
        $data = json_decode($body, true);
        if (!is_array($data)) {
            return null;
        }
        $list = $data['data']['canvasesList'] ?? $data['canvasesList'] ?? null;
        if (!is_array($list) || !isset($list[0]) || !is_array($list[0])) {
            return null;
        }
        $url = $list[0]['canvasUrl'] ?? null;
        return is_string($url) ? $this->validCanvasUrl($url) : null;
    }

    /** [url] if it is an https URL on Spotify's canvas CDN (scdn.co) without surprises, else null. */
    private function validCanvasUrl(string $url): ?string
    {
        if (strlen($url) > 512 || preg_match('/[\s\x00-\x1f]/', $url) === 1) {
            return null;
        }
        $parts = parse_url($url);
        if (!is_array($parts) || ($parts['scheme'] ?? '') !== 'https' || isset($parts['user']) || isset($parts['pass'])) {
            return null;
        }
        $host = strtolower((string) ($parts['host'] ?? ''));
        if ($host !== 'scdn.co' && !str_ends_with($host, '.scdn.co')) {
            return null;
        }
        return $url;
    }

    /**
     * GET without credentials (the canvas upstream). https only, short timeouts.
     *
     * @return array{0:int,1:string}
     */
    private function fetchPublic(string $url): array
    {
        $isLocal = preg_match('#^http://(127\.0\.0\.1|localhost)(:\d+)?/#', $url) === 1;
        if (!str_starts_with($url, 'https://') && !$isLocal) {
            return [0, ''];
        }
        $ch = curl_init($url);
        curl_setopt_array($ch, [
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_FOLLOWLOCATION => false,
            CURLOPT_CONNECTTIMEOUT => 3,
            CURLOPT_TIMEOUT => 5,
            CURLOPT_SSL_VERIFYPEER => true,
            CURLOPT_SSL_VERIFYHOST => 2,
            CURLOPT_PROTOCOLS => $isLocal ? CURLPROTO_HTTP : CURLPROTO_HTTPS,
            CURLOPT_MAXFILESIZE => 256 * 1024,
            CURLOPT_HTTPHEADER => ['Accept: application/json', 'User-Agent: spotube-spicy-proxy/1.0'],
        ]);
        $body = curl_exec($ch);
        $status = (int) curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
        if ($body === false) {
            return [0, ''];
        }
        return [$status, (string) $body];
    }

    /**
     * Validates the request and builds the upstream path with query, or null.
     */
    private function routeToUpstream(string $path): ?string
    {
        if (preg_match('#^/v1/lyrics/([A-Za-z0-9]{1,40})$#', $path, $m) === 1) {
            return '/v1/lyrics/' . rawurlencode($m[1]);
        }

        if ($path === '/v1/tracks/search') {
            $allowed = ['title', 'artist', 'album', 'q', 'duration'];
            $query = [];
            foreach ($allowed as $name) {
                if (!isset($_GET[$name]) || !is_string($_GET[$name])) {
                    continue;
                }
                $value = trim($_GET[$name]);
                if ($value === '' || mb_strlen($value) > self::MAX_PARAM_LENGTH) {
                    continue;
                }
                if ($name === 'duration' && preg_match('/^\d{1,7}(\.\d{1,3})?$/', $value) !== 1) {
                    continue;
                }
                $query[$name] = $value;
            }
            if (!isset($query['title']) && !isset($query['q'])) {
                return null;
            }
            ksort($query);
            return '/v1/tracks/search?' . http_build_query($query, '', '&', PHP_QUERY_RFC3986);
        }

        return null;
    }

    private function clientTokenValid(): bool
    {
        $tokens = array_filter((array) ($this->config['client_tokens'] ?? []), 'is_string');
        if ($tokens === []) {
            return true; // Open proxy: rely on the per-address budget alone.
        }
        $header = (string) ($_SERVER['HTTP_AUTHORIZATION'] ?? $_SERVER['REDIRECT_HTTP_AUTHORIZATION'] ?? '');
        if (preg_match('/^Bearer\s+(\S{1,200})$/', $header, $m) !== 1) {
            return false;
        }
        foreach ($tokens as $token) {
            if ($token !== '' && hash_equals($token, $m[1])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Fixed-window budget per client address. The address is stored only as a
     * salted hash and the files expire with the window.
     *
     * @return int seconds to wait, 0 when the request may go through
     */
    private function rateLimit(): int
    {
        $limit = (int) ($this->config['rate_limit'] ?? 60);
        $window = max(1, (int) ($this->config['rate_window'] ?? 60));
        if ($limit <= 0) {
            return 0;
        }
        $ip = (string) ($_SERVER['REMOTE_ADDR'] ?? '');
        $salt = (string) ($this->config['hash_salt'] ?? '');
        $slot = intdiv(time(), $window);
        $dir = $this->dataDir('ratelimit');
        $file = $dir . '/' . hash('sha256', $salt . '|' . $ip) . '-' . $slot;

        $handle = @fopen($file, 'c+');
        if ($handle === false) {
            return 0; // Never block clients because of a storage problem.
        }
        flock($handle, LOCK_EX);
        $count = (int) stream_get_contents($handle) + 1;
        ftruncate($handle, 0);
        rewind($handle);
        fwrite($handle, (string) $count);
        flock($handle, LOCK_UN);
        fclose($handle);

        if (random_int(1, 100) === 1) {
            $this->sweep($dir, $window * 2);
        }

        return $count > $limit ? ($slot + 1) * $window - time() : 0;
    }

    /** @return array{0:int,1:string,2:array<string,string>} */
    private function fetchUpstream(string $path, string $secret): array
    {
        $base = rtrim((string) ($this->config['upstream'] ?? self::UPSTREAM_DEFAULT), '/');
        // https only; plain http just for a local test upstream.
        $isLocal = preg_match('#^http://(127\.0\.0\.1|localhost)(:\d+)?$#', $base) === 1;
        if (!str_starts_with($base, 'https://') && !$isLocal) {
            return [0, '', []];
        }
        $headers = [];
        $ch = curl_init($base . $path);
        curl_setopt_array($ch, [
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_FOLLOWLOCATION => false,
            CURLOPT_CONNECTTIMEOUT => 5,
            CURLOPT_TIMEOUT => 10,
            CURLOPT_SSL_VERIFYPEER => true,
            CURLOPT_SSL_VERIFYHOST => 2,
            CURLOPT_PROTOCOLS => $isLocal ? CURLPROTO_HTTP : CURLPROTO_HTTPS,
            CURLOPT_MAXFILESIZE => 2 * 1024 * 1024,
            CURLOPT_HTTPHEADER => [
                'Authorization: Bearer ' . $secret,
                'Accept: application/json',
                'User-Agent: spotube-spicy-proxy/1.0',
            ],
            CURLOPT_HEADERFUNCTION => static function ($ch, string $line) use (&$headers): int {
                $parts = explode(':', $line, 2);
                if (count($parts) === 2) {
                    $headers[strtolower(trim($parts[0]))] = trim($parts[1]);
                }
                return strlen($line);
            },
        ]);
        $body = curl_exec($ch);
        $status = (int) curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
        if ($body === false) {
            return [0, '', []];
        }
        return [$status, (string) $body, $headers];
    }

    /** @return array{status:int,body:string}|null */
    private function cacheGet(string $key): ?array
    {
        $file = $this->dataDir('cache') . '/' . $key . '.json';
        if (!is_file($file)) {
            return null;
        }
        $data = json_decode((string) @file_get_contents($file), true);
        if (!is_array($data) || ($data['expires'] ?? 0) < time()) {
            @unlink($file);
            return null;
        }
        return ['status' => (int) $data['status'], 'body' => (string) $data['body']];
    }

    private function cachePut(string $key, int $status, string $body, int $ttl): void
    {
        if ($ttl <= 0) {
            return;
        }
        $dir = $this->dataDir('cache');
        $tmp = $dir . '/' . $key . '.tmp' . bin2hex(random_bytes(4));
        $payload = json_encode(['expires' => time() + $ttl, 'status' => $status, 'body' => $body]);
        if ($payload !== false && @file_put_contents($tmp, $payload) !== false) {
            @rename($tmp, $dir . '/' . $key . '.json');
        }
        if (random_int(1, 200) === 1) {
            $this->sweep($dir, 0);
        }
    }

    /** Deletes files older than $maxAge seconds (cache: expired entries). */
    private function sweep(string $dir, int $maxAge): void
    {
        foreach ((array) glob($dir . '/*') as $file) {
            if (!is_string($file) || !is_file($file)) {
                continue;
            }
            if ($maxAge > 0) {
                if (filemtime($file) < time() - $maxAge) {
                    @unlink($file);
                }
                continue;
            }
            $data = json_decode((string) @file_get_contents($file), true);
            if (!is_array($data) || ($data['expires'] ?? 0) < time()) {
                @unlink($file);
            }
        }
    }

    private function dataDir(string $name): string
    {
        $dir = rtrim((string) $this->config['data_dir'], '/') . '/' . $name;
        if (!is_dir($dir)) {
            @mkdir($dir, 0700, true);
        }
        return $dir;
    }

    private function error(int $status, string $code): void
    {
        http_response_code($status);
        echo json_encode(['error' => ['code' => $code]]);
    }
}
