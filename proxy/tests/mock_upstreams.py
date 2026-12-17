import json, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlparse, parse_qs
hits = {}
class H(BaseHTTPRequestHandler):
    def log_message(self,*a): pass
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query)
        if u.path == '/hits':
            return self.out(200, hits)
        # canvas mock (9101) and spicy mock (9102) share this file by port
        if self.server.server_port == 9102:
            hits['auth:'+str(self.headers.get('Authorization'))] = hits.get('auth:'+str(self.headers.get('Authorization')),0)+1
            return self.out(404, {"Status":404})
        tid = q.get('trackId',[''])[0]
        hits[tid] = hits.get(tid,0)+1
        good = 'https://canvaz.scdn.co/upload/licensor/x/video/y.cnvs.mp4'
        data = {'A':good,'B':'https://evil.example/a.mp4','E':'http://canvaz.scdn.co/a.mp4','F':'https://scdn.co.evil.example/a.mp4'}
        k = tid[0]
        if k in data:
            return self.out(200, {"data":{"canvasesList":[{"canvasUrl":data[k]}]}})
        if k == 'C': return self.out(200, {"data":{"canvasesList":[]}})
        return self.out(500, {"err":1})
    def out(self, code, obj):
        b = json.dumps(obj).encode(); self.send_response(code)
        self.send_header('Content-Type','application/json'); self.send_header('Content-Length',str(len(b))); self.end_headers(); self.wfile.write(b)
import threading
for p in (9101, 9102):
    threading.Thread(target=HTTPServer(('127.0.0.1',p),H).serve_forever, daemon=True).start()
threading.Event().wait()
