#!/bin/bash
# Runs the proxy locally against mock Spicy Lyrics (9102) and Spotify-Canvas-API (9101) servers
# and checks the canvas route. Needs php (with curl) and python3. No real keys involved.
set -u
HERE=$(cd "$(dirname "$0")/.." && pwd); T=$(mktemp -d); trap 'kill $(jobs -p) 2>/dev/null; rm -rf "$T"' EXIT
mkdir -p "$T/public" "$T/data"; cp -r "$HERE/src" "$T/"; cp "$HERE/public/index.php" "$T/public/"
cat > "$T/config.php" <<PHP
<?php return ['secret_key'=>'dummy','upstream'=>'http://127.0.0.1:9102','canvas_upstream'=>'http://127.0.0.1:9101','data_dir'=>'$T/data','rate_limit'=>1000];
PHP
python3 "$HERE/tests/mock_upstreams.py" & php -S 127.0.0.1:9100 -t "$T/public" "$T/public/index.php" >/dev/null 2>&1 & sleep 1
fail=0; check() { out=$(curl -s -w ' [%{http_code}]' "http://127.0.0.1:9100$1"); [[ "$out" == *"$2"* ]] && echo "ok   $1" || { echo "FAIL $1: $out"; fail=1; }; }
check /v1/canvas/AAAAAAAAAAAAAAAAAAAAAA '"canvasUrl":"https://canvaz.scdn.co/upload/licensor/x/video/y.cnvs.mp4"} [200]'
check /v1/canvas/BBBBBBBBBBBBBBBBBBBBBB 'no_canvas"}} [404]'   # not on scdn.co
check /v1/canvas/EEEEEEEEEEEEEEEEEEEEEE 'no_canvas"}} [404]'   # http, not https
check /v1/canvas/FFFFFFFFFFFFFFFFFFFFFF 'no_canvas"}} [404]'   # scdn.co.evil.example
check /v1/canvas/CCCCCCCCCCCCCCCCCCCCCC 'no_canvas"}} [404]'
check /v1/canvas/DDDDDDDDDDDDDDDDDDDDDD 'upstream_unavailable"}} [502]'
check /v1/canvas/short 'not_found"}} [404]'
exit $fail
