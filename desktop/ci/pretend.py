"""Two more pretend things for provider.py: a Chromecast, and a Google Drive (sign-in, files, uploads in pieces)."""
import json, os, re, socket, ssl, struct, subprocess, tempfile, threading, time, urllib.parse, urllib.request

class Chromecast:
    """Speaks Cast V2: fetches what it is told to play, and says it plays once pictures came."""
    NS = "urn:x-cast:com.google.cast."
    def __init__(self, port):
        d = tempfile.mkdtemp(); key, cert = os.path.join(d, "k"), os.path.join(d, "c")
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", key, "-out", cert, "-days", "2", "-subj", "//CN=tv" if os.name == "nt" else "/CN=tv"], check=True, capture_output=True)
        x = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); x.load_cert_chain(cert, key); s = socket.create_server(("127.0.0.1", port))
        self.x, self.s, self.seen = x, s, []; threading.Thread(target=self.run, daemon=True).start()
    def run(self):
        while True:
            c, _ = self.s.accept(); threading.Thread(target=self.talk, args=(c,), daemon=True).start()
    def talk(self, raw):
        try:
            c = self.x.wrap_socket(raw, server_side=True); self.lock = threading.Lock()
            while True:
                n = struct.unpack(">I", self.take(c, 4))[0]; m = self.read(self.take(c, n)); j = json.loads(m[6]); t = j["type"]; i = j.get("requestId", 0)
                if t == "PING": self.say(c, self.NS + "tp.heartbeat", m[3], {"type": "PONG"})
                elif t == "LAUNCH" or t == "GET_STATUS" and m[3] == "receiver-0": self.home(c, i, t == "LAUNCH")
                elif t == "LOAD": self.seen.append(j["media"]); self.media(c, i, "BUFFERING", 0); threading.Thread(target=self.fetch, args=(c, i, j["media"], j.get("currentTime", 0)), daemon=True).start()
                elif t in ("PLAY", "PAUSE", "SEEK"): self.at = j.get("currentTime", getattr(self, "at", 0)); self.media(c, i, "PAUSED" if t == "PAUSE" else "PLAYING", self.at)
        except (OSError, EOFError, struct.error): pass
    def fetch(self, c, i, media, at):
        try:
            u = media["contentId"]; b = urllib.request.urlopen(u, timeout=30).read(200_000); self.at = at
            while b.startswith(b"#EXTM3U"): u = urllib.parse.urljoin(u, [l for l in b.decode().splitlines() if l and not l.startswith("#")][0]); b = urllib.request.urlopen(u, timeout=30).read(200_000)
            self.media(c, i, "PLAYING" if len(b) > 50_000 else "IDLE", at)
        except Exception as e: print("pretend TV:", e, flush=True); self.media(c, i, "IDLE", 0)
    def home(self, c, i, app): self.say(c, self.NS + "receiver", "receiver-0", {"type": "RECEIVER_STATUS", "requestId": i, "status": {"volume": {"level": .4, "muted": False}, "applications": [{"appId": "CC1AD845", "sessionId": "s1", "transportId": "web-1"}] if app else []}})
    def media(self, c, i, state, at): self.say(c, self.NS + "media", "web-1", {"type": "MEDIA_STATUS", "requestId": i, "status": [{"mediaSessionId": 7, "playerState": state, "currentTime": at} | ({"idleReason": "ERROR"} if state == "IDLE" else {})]})
    def say(self, c, ns, who, j):
        def text(n, s): s = s.encode(); return bytes([n << 3 | 2]) + self.number(len(s)) + s
        b = b"\x08\x00" + text(2, who) + text(3, "sender-ghost") + text(4, ns) + b"\x28\x00" + text(6, json.dumps(j))
        with self.lock: c.sendall(struct.pack(">I", len(b)) + b)
    @staticmethod
    def number(n):
        o = b""
        while n > 127: o += bytes([n & 127 | 128]); n >>= 7
        return o + bytes([n])
    @staticmethod
    def read(b):
        o, p = {}, 0
        def num():
            nonlocal p; v = s = 0
            while True:
                x = b[p]; p += 1; v |= (x & 127) << s; s += 7
                if x < 128: return v
        while p < len(b):
            k = num(); v = num()
            if k & 7 == 2: o[k >> 3] = b[p:p + v].decode("utf-8", "replace"); p += v
            else: o[k >> 3] = v
        return o
    @staticmethod
    def take(c, n):
        b = b""
        while len(b) < n:
            g = c.recv(n - len(b))
            if not g: raise EOFError
            b += g
        return b

class Drive:
    """Under /google/: the code is accepted the second time the app asks."""
    def __init__(self): self.files, self.up, self.asked, self.n = {}, {}, 0, 0
    def name(self): self.n += 1; return f"file{self.n}"
    def handle(self, h, method, u, q):
        p = u.path[len("/google/"):]; body = h.rfile.read(int(h.headers.get("Content-Length") or 0)); form = dict(urllib.parse.parse_qsl(body.decode("latin-1"))) if method == "POST" and p in ("device/code", "token", "revoke") else {}
        def no(code, why): h.send_response(code); b = json.dumps({"error": why}).encode(); h.send_header("Content-Length", str(len(b))); h.end_headers(); h.wfile.write(b)
        if p == "device/code": return h.send({"device_code": "d", "user_code": "WXYZ-1234", "verification_url": "https://www.google.com/device", "expires_in": 600, "interval": 1}) if form.get("client_id") == "goodclient" else no(401, "invalid_client")
        if p == "token":
            self.asked += 1
            if form["grant_type"] != "refresh_token" and self.asked < 4: return no(428, "authorization_pending")
            return h.send({"access_token": "t", "refresh_token": "r", "expires_in": 3600, "scope": "https://www.googleapis.com/auth/drive.file"})
        if p == "revoke": return h.send({})
        if p.startswith("session/"): return self.piece(h, p[8:], body)
        if h.headers.get("Authorization") != "Bearer t": return no(401, "who?")
        if p == "drive/v3/about": return h.send({"user": {"emailAddress": "someone@example.com"}})
        if p == "upload/drive/v3/files" and method == "POST" and q.get("uploadType") == "resumable":
            i = self.name(); self.up[i] = [json.loads(body)["name"], bytearray()]; h.send_response(200); h.send_header("Location", f"http://{h.headers['Host']}/google/session/{i}"); h.send_header("Content-Length", "0"); h.end_headers(); return
        if p == "drive/v3/files" and method == "POST": i = self.name(); self.files[i] = (json.loads(body)["name"], None); return h.send({"id": i})
        if p == "drive/v3/files":
            m = re.match(r"name (=|contains) '([^']*)'", q["q"]); return h.send({"files": [{"id": i, "name": n, "size": str(len(b or b""))} for i, (n, b) in self.files.items() if (m[2] == n if m[1] == "=" else m[2] in n)]})
        i = p.rsplit("/", 1)[1]
        if i not in self.files: return no(404, "gone")
        if method == "DELETE": del self.files[i]; h.send_response(204); h.end_headers(); return
        b = self.files[i][1]
        if q.get("alt") != "media": return h.send({"size": str(len(b))})
        a = int((re.match(r"bytes=(\d+)-", h.headers.get("Range", "")) or [0, 0])[1]); h.send_response(206); h.send_header("Content-Type", "video/mp2t"); h.send_header("Content-Range", f"bytes {a}-{len(b) - 1}/{len(b)}"); h.send_header("Content-Length", str(len(b) - a)); h.end_headers(); h.wfile.write(b[a:])
    def piece(self, h, i, body):
        name, have = self.up[i]; m = re.match(r"bytes (\d+)-(\d+)/(\d+)", h.headers["Content-Range"])
        if m and int(m[1]) == len(have): have += body
        if m and len(have) == int(m[3]): self.files[i] = (name, bytes(have)); return h.send({"id": i})
        h.send_response(308); h.send_header("Content-Length", "0")
        if have: h.send_header("Range", f"bytes=0-{len(have) - 1}")
        h.end_headers()
