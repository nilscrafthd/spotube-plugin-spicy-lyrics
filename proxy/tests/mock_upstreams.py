"""Mock servers for the proxy's smoke test; no real keys or Spotify access involved.

9101  a Spotify-Canvas-API instance (canvas_upstream mode)
9102  the Spicy Lyrics API (always 404; records the Authorization header it got)
9103  Spotify itself: TOTP secret list, /api/server-time, /api/token, /canvaz-cache/v0/canvases
"""
import hashlib, hmac, json, struct, threading, time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlparse, parse_qs

GOOD = 'https://canvaz.scdn.co/upload/licensor/x/video/y.cnvs.mp4'
SECRETS = {"58": [1, 2, 3], "60": [99, 111, 47, 88, 49, 56, 118, 65, 52, 67, 50, 104, 117, 101, 55, 94, 95, 75, 94, 49, 69, 36]}
COOKIE = 'testcookie'
hits = {}


def secret_bytes(data):
    return ''.join(str(v ^ ((i % 33) + 9)) for i, v in enumerate(data)).encode()


def totp(key, counter):
    h = hmac.new(key, struct.pack('>Q', counter), hashlib.sha1).digest()
    o = h[19] & 15
    return '%06d' % ((struct.unpack('>I', h[o:o + 4])[0] & 0x7fffffff) % 1000000)


def varint(n):
    out = b''
    while True:
        b = n & 0x7f; n >>= 7
        out += bytes([b | 0x80 if n else b])
        if not n: return out


def read_varint(buf, pos):
    r = shift = 0
    while True:
        b = buf[pos]; pos += 1
        r |= (b & 0x7f) << shift; shift += 7
        if not b & 0x80: return r, pos


def fields(buf):
    pos = 0
    while pos < len(buf):
        tag, pos = read_varint(buf, pos)
        assert tag & 7 == 2, 'only length-delimited expected'
        n, pos = read_varint(buf, pos)
        yield tag >> 3, buf[pos:pos + n]; pos += n


def ld(number, payload):
    return varint(number << 3 | 2) + varint(len(payload)) + payload


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def out(self, code, obj, raw=None, ctype='application/json'):
        b = raw if raw is not None else json.dumps(obj).encode()
        self.send_response(code); self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query); port = self.server.server_port
        if u.path == '/hits': return self.out(200, hits)
        if port == 9102:
            k = 'auth:' + str(self.headers.get('Authorization')); hits[k] = hits.get(k, 0) + 1
            return self.out(404, {"Status": 404})
        if port == 9103: return self.spotify_get(u, q)
        tid = q.get('trackId', [''])[0]
        hits[tid] = hits.get(tid, 0) + 1
        data = {'A': GOOD, 'B': 'https://evil.example/a.mp4', 'E': 'http://canvaz.scdn.co/a.mp4', 'F': 'https://scdn.co.evil.example/a.mp4'}
        if tid[:1] in data: return self.out(200, {"data": {"canvasesList": [{"canvasUrl": data[tid[0]]}]}})
        if tid[:1] == 'C': return self.out(200, {"data": {"canvasesList": []}})
        return self.out(500, {"err": 1})

    def spotify_get(self, u, q):
        hits[u.path] = hits.get(u.path, 0) + 1
        if u.path == '/secrets.json': return self.out(200, SECRETS)
        if u.path == '/api/server-time': return self.out(200, {"serverTime": int(time.time())})
        if u.path == '/api/token':
            if self.headers.get('Cookie') != 'sp_dc=' + COOKIE:
                return self.out(200, {"accessToken": "anon", "isAnonymous": True})
            key = secret_bytes(SECRETS['60']); now = int(time.time())
            ok = q['totpVer'] == ['60'] and q['totp'][0] in {totp(key, now // 30 + d) for d in (-1, 0, 1)} \
                and q['totpServer'][0] == totp(key, (now * 1000 // 30) // 30000) \
                and q['productType'] == ['mobile-web-player']
            if not ok: return self.out(400, {"error": "bad totp"})
            return self.out(200, {"accessToken": "tok-%d" % hits[u.path], "isAnonymous": False,
                                  "accessTokenExpirationTimestampMs": (now + 3600) * 1000})
        self.out(404, {})

    def do_POST(self):
        if self.server.server_port != 9103 or self.path != '/canvaz-cache/v0/canvases': return self.out(404, {})
        body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        hits['canvases'] = hits.get('canvases', 0) + 1
        if not str(self.headers.get('Authorization')).startswith('Bearer tok-'): return self.out(401, {})
        # CanvasRequest{ tracks=1: Track{ track_uri=1 } }
        (_, track), = fields(body); (_, uri), = fields(track); uri = uri.decode()
        assert uri.startswith('spotify:track:')
        k = uri[len('spotify:track:'):][:1]
        urls = {'A': GOOD, 'B': 'https://evil.example/a.mp4'}
        if k == 'D': return self.out(500, {})
        if k == 'U' and hits['canvases'] % 2: return self.out(401, {})  # stale token once
        canvases = b''
        if k in urls or k == 'U':
            canvas = ld(1, b'id') + ld(2, (urls.get(k) or GOOD).encode()) + ld(5, uri.encode()) \
                + ld(6, ld(2, b'Artist')) + ld(9, b'other') + ld(11, b'spotify:canvas:x')
            canvases = ld(1, canvas)
        self.out(200, None, raw=canvases, ctype='application/protobuf')


for port in (9101, 9102, 9103):
    threading.Thread(target=HTTPServer(('127.0.0.1', port), H).serve_forever, daemon=True).start()
threading.Event().wait()
