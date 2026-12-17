<?php
/**
 * Spotify Canvas lookup, built into the proxy (no second service needed).
 *
 * Asks Spotify's canvas cache (the endpoint the mobile app uses) for the canvas video of a
 * track, with the web player's access token that is requested with a session cookie ("sp_dc")
 * of a Spotify account. Undocumented endpoints: they can change at any time and using them
 * may conflict with Spotify's terms. The sequence follows Paxsenix0/Spotify-Canvas-API
 * (https://github.com/Paxsenix0/Spotify-Canvas-API, GPL-3.0): TOTP secrets by xyloflake/
 * spot-secrets-go, token from /api/token, protobuf request to /canvaz-cache/v0/canvases.
 *
 * The cookie stays on this server (config.php "canvas_sp_dc" or env SPOTIFY_SP_DC): it is
 * never sent anywhere but Spotify, never logged and never part of a response.
 */

declare(strict_types=1);

/** The lookup failed (not "no canvas"): bad cookie, Spotify unreachable or changed. */
final class SpotifyCanvasException extends RuntimeException
{
}

final class SpotifyCanvas
{
    private const WEB = 'https://open.spotify.com';
    private const SPCLIENT = 'https://spclient.wg.spotify.com';
    private const SECRETS_URL = 'https://raw.githubusercontent.com/xyloflake/spot-secrets-go/refs/heads/main/secrets/secretDict.json';
    private const SECRETS_TTL = 3600;
    private const USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/127.0.0.0 Safari/537.36';
    /** Last resort when the secrets list cannot be fetched; Spotify rotates them, so it ages out. */
    private const FALLBACK_SECRET = [99, 111, 47, 88, 49, 56, 118, 65, 52, 67, 50, 104, 117, 101, 55, 94, 95, 75, 94, 49, 69, 36, 85, 64, 74, 60];

    private string $spDc;
    private string $dir;
    private string $web;
    private string $spclient;
    private string $secretsUrl;

    /**
     * @param string $spDc    the account's sp_dc cookie value
     * @param string $dataDir the proxy's data directory (token and secrets are cached below it)
     * @param array<string,mixed> $config optional overrides "spotify_web", "spotify_spclient",
     *                                    "totp_secrets_url" (for tests or a mirror)
     */
    public function __construct(string $spDc, string $dataDir, array $config = [])
    {
        $this->spDc = trim($spDc);
        $this->dir = rtrim($dataDir, '/') . '/canvas';
        $this->web = rtrim((string) ($config['spotify_web'] ?? self::WEB), '/');
        $this->spclient = rtrim((string) ($config['spotify_spclient'] ?? self::SPCLIENT), '/');
        $this->secretsUrl = (string) ($config['totp_secrets_url'] ?? self::SECRETS_URL);
        if (!is_dir($this->dir)) {
            @mkdir($this->dir, 0700, true);
        }
    }

    /**
     * The canvas video URL of a Spotify track, or null when it has none.
     *
     * @throws SpotifyCanvasException when Spotify could not answer
     */
    public function urlFor(string $trackId): ?string
    {
        for ($attempt = 0; $attempt < 2; $attempt++) {
            $token = $this->accessToken($attempt > 0);
            [$status, $body] = $this->http(
                'POST',
                $this->spclient . '/canvaz-cache/v0/canvases',
                [
                    'Accept: application/protobuf',
                    'Content-Type: application/x-www-form-urlencoded',
                    'Accept-Language: en',
                    'User-Agent: Spotify/9.0.34.593 iOS/18.4 (iPhone15,3)',
                    'Authorization: Bearer ' . $token,
                ],
                self::encodeRequest('spotify:track:' . $trackId)
            );
            if ($status === 401 || $status === 403) {
                continue; // The cached token went stale: fetch a fresh one once.
            }
            if ($status !== 200) {
                throw new SpotifyCanvasException('canvas request answered HTTP ' . $status);
            }
            return self::firstCanvasUrl($body);
        }
        throw new SpotifyCanvasException('Spotify refused the access token (is canvas_sp_dc still valid?)');
    }

    // ---------------------------------------------------------------- token

    private function accessToken(bool $forceNew): string
    {
        $file = $this->dir . '/token.json';
        if (!$forceNew) {
            $saved = json_decode((string) @file_get_contents($file), true);
            if (is_array($saved) && is_string($saved['token'] ?? null) && (int) ($saved['expires'] ?? 0) > time() + 60) {
                return $saved['token'];
            }
        }

        [$version, $secret] = $this->totpSecret();
        $nowMs = (int) floor(microtime(true) * 1000);
        $serverMs = $this->serverTimeMs() ?? $nowMs;
        $query = http_build_query([
            'reason' => 'init',
            'productType' => 'mobile-web-player',
            'totp' => self::totp($secret, intdiv($nowMs, 30000)),
            'totpVer' => $version,
            // Spotify's own client derives this one from the time in an odd way; it is
            // accepted as is.
            'totpServer' => self::totp($secret, intdiv(intdiv($serverMs, 30), 30000)),
        ], '', '&', PHP_QUERY_RFC3986);

        [$status, $body] = $this->http('GET', $this->web . '/api/token?' . $query, $this->webHeaders());
        $data = json_decode($body, true);
        if ($status !== 200 || !is_array($data) || !is_string($data['accessToken'] ?? null) || $data['accessToken'] === '') {
            throw new SpotifyCanvasException('token request answered HTTP ' . $status);
        }
        if (($data['isAnonymous'] ?? false) === true) {
            // Spotify hands out an anonymous token for a missing or expired cookie.
            throw new SpotifyCanvasException('sp_dc was not accepted (anonymous token): renew canvas_sp_dc');
        }

        $expiresMs = (int) ($data['accessTokenExpirationTimestampMs'] ?? 0);
        $expires = $expiresMs > 0 ? intdiv($expiresMs, 1000) : time() + 600;
        $this->writePrivate($file, (string) json_encode(['token' => $data['accessToken'], 'expires' => $expires]));
        return $data['accessToken'];
    }

    private function serverTimeMs(): ?int
    {
        try {
            [$status, $body] = $this->http('GET', $this->web . '/api/server-time', $this->webHeaders());
        } catch (SpotifyCanvasException) {
            return null;
        }
        $data = json_decode($body, true);
        $t = is_array($data) ? ($data['serverTime'] ?? null) : null;
        return $status === 200 && is_numeric($t) ? (int) $t * 1000 : null;
    }

    /** @return string[] */
    private function webHeaders(): array
    {
        return [
            'Accept: application/json',
            'User-Agent: ' . self::USER_AGENT,
            'Origin: https://open.spotify.com/',
            'Referer: https://open.spotify.com/',
            'Cookie: sp_dc=' . $this->spDc,
        ];
    }

    // ---------------------------------------------------------------- TOTP

    /**
     * The newest TOTP secret of the public list (cached for an hour), as [version, key bytes].
     *
     * @return array{0:string,1:string}
     */
    private function totpSecret(): array
    {
        $file = $this->dir . '/totp-secrets.json';
        $saved = json_decode((string) @file_get_contents($file), true);
        $fresh = is_array($saved) && (int) ($saved['fetched'] ?? 0) > time() - self::SECRETS_TTL;
        $secrets = $fresh ? ($saved['secrets'] ?? null) : null;

        if (!is_array($secrets)) {
            try {
                [$status, $body] = $this->http('GET', $this->secretsUrl, ['Accept: application/json', 'User-Agent: ' . self::USER_AGENT]);
                $list = json_decode($body, true);
                if ($status === 200 && is_array($list) && $list !== []) {
                    $secrets = $list;
                    $this->writePrivate($file, (string) json_encode(['fetched' => time(), 'secrets' => $secrets]));
                }
            } catch (SpotifyCanvasException) {
                // Fall through to the stale copy.
            }
            if (!is_array($secrets) && is_array($saved)) {
                $secrets = $saved['secrets'] ?? null; // Better a stale secret than none.
            }
        }

        if (is_array($secrets) && $secrets !== []) {
            $versions = array_filter(array_keys($secrets), 'is_numeric');
            if ($versions !== []) {
                $newest = (string) max(array_map('intval', $versions));
                $data = $secrets[$newest] ?? null;
                if (is_array($data) && $data !== []) {
                    return [$newest, self::secretBytes($data)];
                }
            }
        }
        return ['19', self::secretBytes(self::FALLBACK_SECRET)];
    }

    /**
     * Key bytes from the list's numbers: each is XORed with ((index % 33) + 9), and the results
     * are written as decimal text one after another; that text is the key.
     *
     * @param array<int,mixed> $data
     */
    public static function secretBytes(array $data): string
    {
        $text = '';
        foreach (array_values($data) as $i => $v) {
            $text .= (string) (((int) $v) ^ (($i % 33) + 9));
        }
        return $text;
    }

    /** RFC 6238 / 4226 code (SHA-1) for a 30 s step [counter]. */
    public static function totp(string $key, int $counter, int $digits = 6): string
    {
        $hash = hash_hmac('sha1', pack('J', $counter), $key, true);
        $offset = ord($hash[19]) & 0x0f;
        $bin = ((ord($hash[$offset]) & 0x7f) << 24) | (ord($hash[$offset + 1]) << 16)
            | (ord($hash[$offset + 2]) << 8) | ord($hash[$offset + 3]);
        return str_pad((string) ($bin % (10 ** $digits)), $digits, '0', STR_PAD_LEFT);
    }

    // ------------------------------------------------------------- protobuf

    /** CanvasRequest { repeated Track tracks = 1 } with Track { string track_uri = 1 }. */
    public static function encodeRequest(string $trackUri): string
    {
        $track = "\x0a" . self::varint(strlen($trackUri)) . $trackUri;
        return "\x0a" . self::varint(strlen($track)) . $track;
    }

    /** canvas_url (field 2) of the first Canvas (field 1) in a CanvasResponse, or null. */
    public static function firstCanvasUrl(string $body): ?string
    {
        foreach (self::fields($body) as [$number, $value]) {
            if ($number !== 1 || !is_string($value)) {
                continue;
            }
            foreach (self::fields($value) as [$inner, $text]) {
                if ($inner === 2 && is_string($text) && $text !== '') {
                    return $text;
                }
            }
        }
        return null;
    }

    private static function varint(int $n): string
    {
        $out = '';
        do {
            $byte = $n & 0x7f;
            $n >>= 7;
            $out .= chr($n > 0 ? $byte | 0x80 : $byte);
        } while ($n > 0);
        return $out;
    }

    /**
     * Fields of a protobuf message as [number, value]: length-delimited ones as strings,
     * varints as ints, fixed-width ones skipped. Stops quietly at malformed input.
     *
     * @return array<int,array{0:int,1:string|int}>
     */
    private static function fields(string $bytes): array
    {
        $fields = [];
        $pos = 0;
        $len = strlen($bytes);
        while ($pos < $len) {
            $tag = self::readVarint($bytes, $pos);
            if ($tag === null) {
                break;
            }
            $number = $tag >> 3;
            switch ($tag & 7) {
                case 0:
                    $v = self::readVarint($bytes, $pos);
                    if ($v === null) {
                        return $fields;
                    }
                    $fields[] = [$number, $v];
                    break;
                case 2:
                    $size = self::readVarint($bytes, $pos);
                    if ($size === null || $size < 0 || $pos + $size > $len) {
                        return $fields;
                    }
                    $fields[] = [$number, substr($bytes, $pos, $size)];
                    $pos += $size;
                    break;
                case 1:
                    $pos += 8;
                    break;
                case 5:
                    $pos += 4;
                    break;
                default:
                    return $fields;
            }
        }
        return $fields;
    }

    private static function readVarint(string $bytes, int &$pos): ?int
    {
        $result = 0;
        for ($shift = 0; $shift < 64; $shift += 7) {
            if ($pos >= strlen($bytes)) {
                return null;
            }
            $b = ord($bytes[$pos++]);
            $result |= ($b & 0x7f) << $shift;
            if (($b & 0x80) === 0) {
                return $result;
            }
        }
        return null;
    }

    // ----------------------------------------------------------------- http

    /**
     * @param string[] $headers
     * @return array{0:int,1:string}
     * @throws SpotifyCanvasException on transport errors
     */
    private function http(string $method, string $url, array $headers, ?string $body = null): array
    {
        // https only; plain http just for a local test double.
        $isLocal = preg_match('#^http://(127\.0\.0\.1|localhost)(:\d+)?/#', $url) === 1;
        if (!str_starts_with($url, 'https://') && !$isLocal) {
            throw new SpotifyCanvasException('refusing a non-https URL');
        }
        $ch = curl_init($url);
        $options = [
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_FOLLOWLOCATION => false,
            CURLOPT_CONNECTTIMEOUT => 3,
            CURLOPT_TIMEOUT => 6,
            CURLOPT_SSL_VERIFYPEER => true,
            CURLOPT_SSL_VERIFYHOST => 2,
            CURLOPT_PROTOCOLS => $isLocal ? CURLPROTO_HTTP : CURLPROTO_HTTPS,
            CURLOPT_MAXFILESIZE => 512 * 1024,
            CURLOPT_ENCODING => '', // gzip/br as offered by curl
            CURLOPT_HTTPHEADER => $headers,
        ];
        if ($method === 'POST') {
            $options[CURLOPT_POST] = true;
            $options[CURLOPT_POSTFIELDS] = (string) $body;
        }
        curl_setopt_array($ch, $options);
        $out = curl_exec($ch);
        $status = (int) curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
        if ($out === false) {
            throw new SpotifyCanvasException('transport error: ' . curl_errno($ch));
        }
        return [$status, (string) $out];
    }

    private function writePrivate(string $file, string $content): void
    {
        $tmp = $file . '.tmp' . bin2hex(random_bytes(4));
        if (@file_put_contents($tmp, $content) !== false) {
            @chmod($tmp, 0600);
            @rename($tmp, $file);
        }
    }
}
