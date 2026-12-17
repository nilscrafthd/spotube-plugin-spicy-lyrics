#!/bin/bash
# Runs the proxy locally against mock servers (tests/mock_upstreams.py) and checks the canvas
# route in both modes: built-in Spotify client (port 9104) and external Canvas API (port 9100).
# Needs php (with curl) and python3. No real keys or Spotify access involved.
set -u
HERE=$(cd "$(dirname "$0")/.." && pwd); T=$(mktemp -d); trap 'kill $(jobs -p) 2>/dev/null; rm -rf "$T"' EXIT
mkdir -p "$T/ext/public" "$T/ext/data" "$T/sp/public" "$T/sp/data"
for m in ext sp; do cp -r "$HERE/src" "$T/$m/"; cp "$HERE/public/index.php" "$T/$m/public/"; done
cat > "$T/ext/config.php" <<PHP
<?php return ['secret_key'=>'dummy','upstream'=>'http://127.0.0.1:9102','canvas_upstream'=>'http://127.0.0.1:9101','data_dir'=>'$T/ext/data','rate_limit'=>1000];
PHP
cat > "$T/sp/config.php" <<PHP
<?php return ['secret_key'=>'dummy','upstream'=>'http://127.0.0.1:9102','canvas_sp_dc'=>'testcookie','data_dir'=>'$T/sp/data','rate_limit'=>1000,
  'spotify_web'=>'http://127.0.0.1:9103','spotify_spclient'=>'http://127.0.0.1:9103','totp_secrets_url'=>'http://127.0.0.1:9103/secrets.json'];
PHP
python3 "$HERE/tests/mock_upstreams.py" &
php -S 127.0.0.1:9100 -t "$T/ext/public" "$T/ext/public/index.php" >/dev/null 2>&1 &
php -S 127.0.0.1:9104 -t "$T/sp/public" "$T/sp/public/index.php" >"$T/sp.log" 2>&1 &
sleep 1
fail=0
check() { out=$(curl -s -w ' [%{http_code}]' "http://127.0.0.1:$1$2"); [[ "$out" == *"$3"* ]] && echo "ok   :$1$2" || { echo "FAIL :$1$2 -> $out"; fail=1; }; }
GOOD='"canvasUrl":"https://canvaz.scdn.co/upload/licensor/x/video/y.cnvs.mp4"} [200]'
echo "-- external Canvas API (canvas_upstream)"
check 9100 /v1/canvas/AAAAAAAAAAAAAAAAAAAAAA "$GOOD"
check 9100 /v1/canvas/BBBBBBBBBBBBBBBBBBBBBB 'no_canvas"}} [404]'   # not on scdn.co
check 9100 /v1/canvas/EEEEEEEEEEEEEEEEEEEEEE 'no_canvas"}} [404]'   # http, not https
check 9100 /v1/canvas/FFFFFFFFFFFFFFFFFFFFFF 'no_canvas"}} [404]'   # scdn.co.evil.example
check 9100 /v1/canvas/CCCCCCCCCCCCCCCCCCCCCC 'no_canvas"}} [404]'
check 9100 /v1/canvas/DDDDDDDDDDDDDDDDDDDDDD 'upstream_unavailable"}} [502]'
check 9100 /v1/canvas/short 'not_found"}} [404]'
echo "-- built-in Spotify client (canvas_sp_dc)"
check 9104 /v1/canvas/AAAAAAAAAAAAAAAAAAAAAA "$GOOD"
check 9104 /v1/canvas/AAAAAAAAAAAAAAAAAAAAAA "$GOOD"                  # cached
check 9104 /v1/canvas/BBBBBBBBBBBBBBBBBBBBBB 'no_canvas"}} [404]'   # evil host filtered
check 9104 /v1/canvas/CCCCCCCCCCCCCCCCCCCCCC 'no_canvas"}} [404]'   # no canvas for the track
check 9104 /v1/canvas/DDDDDDDDDDDDDDDDDDDDDD 'upstream_unavailable"}} [502]'
check 9104 /v1/canvas/UUUUUUUUUUUUUUUUUUUUUU "$GOOD"                  # stale token: refreshed once
hits=$(curl -s http://127.0.0.1:9103/hits)
python3 - "$hits" <<'PY' || fail=1
import json, sys
h = json.loads(sys.argv[1])
assert h['/secrets.json'] == 1, h            # list fetched once, then cached
assert h['/api/token'] == 2, h               # one token reused, one refresh after the 401
assert h['canvases'] == 6, h                 # A, B, C, D, and U twice (401, then retried); the second A was cached
print('ok   upstream hits', {k: h[k] for k in ('/secrets.json', '/api/token', 'canvases')})
PY
echo "-- wrong cookie"
sed -i "s/'canvas_sp_dc'=>'testcookie'/'canvas_sp_dc'=>'wrong'/" "$T/sp/config.php"; rm -rf "$T/sp/data/"*
check 9104 /v1/canvas/AAAAAAAAAAAAAAAAAAAAAB 'upstream_unavailable"}} [502]'
grep -q wrong "$T/sp.log" && { echo "FAIL cookie value leaked into the log"; fail=1; } || echo "ok   cookie not in log"
exit $fail
