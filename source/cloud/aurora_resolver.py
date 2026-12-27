#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Aurora Cloud Resolver (HyperDownload 3.0, §8) — optional companion backend.

Zero-dependency (Python stdlib only). Responsibilities:
  - URL classification (direct media / HLS / DASH / platform page)
  - Authorized metadata discovery via safe HEAD/Range probing
  - SSRF prevention (private/loopback/link-local/CGNAT/ULA blocked)
  - Token authentication + per-token rate limiting
  - Temporary retention: no URL/body logging beyond counters (§15)

Endpoints:
  GET  /health            → {"ok":true,"version":"..."}
  POST /resolve {url}     → {"kind":"direct|hls|dash|page","url":...,"meta":{...}}
                            501 when the page needs an authorized adapter
                            that is not installed on this deployment.

Deployment: see README_DEPLOY.md (systemd + Caddy TLS, or any WSGI-less host).
The Android client enables this only when the user configures URL + token in
Settings; the client keeps working fully offline when it is absent.
"""
import ipaddress
import json
import socket
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

VERSION = "aurora-resolver 1.0"
TOKENS = {"change-me"}          # replace via AURORA_TOKENS env in the unit file
RATE_LIMIT = 30                 # requests per window per token
RATE_WINDOW = 60.0
MAX_BODY = 4096
HOPS = 3
TIMEOUT = 8

_media_ext = (".mp4", ".m4v", ".webm", ".mkv", ".mov", ".m4a", ".mp3",
              ".ogg", ".opus", ".wav", ".jpg", ".jpeg", ".png", ".webp",
              ".gif", ".ts")
_buckets = {}
_lock = threading.Lock()


def rate_ok(token):
    now = time.time()
    with _lock:
        b = _buckets.setdefault(token, [])
        while b and now - b[0] > RATE_WINDOW:
            b.pop(0)
        if len(b) >= RATE_LIMIT:
            return False
        b.append(now)
        return True


def host_is_private(host):
    try:
        infos = socket.getaddrinfo(host, None)
        for info in infos:
            ip = ipaddress.ip_address(info[4][0])
            if (ip.is_private or ip.is_loopback or ip.is_link_local
                    or ip.is_unspecified or ip.is_multicast
                    or ip in ipaddress.ip_network("100.64.0.0/10")
                    or ip in ipaddress.ip_network("fc00::/7")):
                return True
        return False
    except Exception:
        return True


def normalize(url):
    u = (url or "").strip()
    if not u:
        return ""
    if "://" not in u:
        u = "https://" + u
    p = urllib.parse.urlsplit(u)
    if p.scheme not in ("http", "https"):
        return ""
    # strip tracking params
    q = [(k, v) for k, v in urllib.parse.parse_qsl(p.query, keep_blank_values=True)
         if not (k.lower().startswith("utm_") or k.lower() in
                 ("fbclid", "gclid", "igsh", "igshid", "si", "ref", "ref_src",
                  "feature", "mibextid", "rdid"))]
    return urllib.parse.urlunsplit((p.scheme, p.netloc.lower(), p.path,
                                    urllib.parse.urlencode(q), ""))


def classify(url):
    path = urllib.parse.urlsplit(url).path.lower()
    if path.endswith(".m3u8"):
        return "hls"
    if path.endswith(".mpd"):
        return "dash"
    for e in _media_ext:
        if path.endswith(e):
            return "direct"
    return "page"


def probe(url):
    """Safe metadata discovery: redirect cap, private-IP refusal, HEAD→Range."""
    cur = normalize(url)
    for _ in range(HOPS):
        p = urllib.parse.urlsplit(cur)
        if host_is_private(p.hostname):
            return {"error": "private-address-blocked"}
        req = urllib.request.Request(cur, method="HEAD", headers={
            "User-Agent": "Mozilla/5.0 (Linux; Android) BooooAurora/7.0"})
        try:
            with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
                return read_meta(r, cur)
        except urllib.error.HTTPError as e:
            if e.code in (405, 501):
                req = urllib.request.Request(cur, headers={
                    "Range": "bytes=0-0",
                    "User-Agent": "Mozilla/5.0 (Linux; Android) BooooAurora/7.0"})
                try:
                    with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
                        m = read_meta(r, cur)
                        if r.status == 206:
                            m["ranges"] = True
                            cr = r.headers.get("Content-Range", "")
                            if "/" in cr:
                                try:
                                    m["length"] = int(cr.rsplit("/", 1)[1])
                                except Exception:
                                    pass
                        return m
                except Exception as e2:
                    return {"error": str(e2)}
            return {"error": "HTTP %d" % e.code}
        except Exception as e:
            return {"error": str(e)}
    return {"error": "redirect-cap-reached"}


def read_meta(resp, final_url):
    h = resp.headers
    meta = {"finalUrl": final_url, "status": resp.status}
    try:
        meta["length"] = int(h.get("Content-Length", "-1"))
    except Exception:
        meta["length"] = -1
    meta["mime"] = h.get("Content-Type", "")
    meta["ranges"] = h.get("Accept-Ranges", "").lower() == "bytes"
    meta["etag"] = h.get("ETag", "")
    meta["lastMod"] = h.get("Last-Modified", "")
    mime = meta["mime"].lower()
    path = urllib.parse.urlsplit(final_url).path.lower()
    if path.endswith(".m3u8") or "mpegurl" in mime:
        meta["kind"] = "hls"
    elif path.endswith(".mpd") or "dash+xml" in mime:
        meta["kind"] = "dash"
    elif mime.startswith(("video/", "audio/", "image/")):
        meta["kind"] = "direct"
    else:
        meta["kind"] = "page"
    return meta


class Handler(BaseHTTPRequestHandler):
    server_version = VERSION

    def _send(self, code, obj):
        body = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/health":
            self._send(200, {"ok": True, "version": VERSION,
                             "tokens": len(TOKENS), "rateLimit": RATE_LIMIT})
        else:
            self._send(404, {"error": "not-found"})

    def do_POST(self):
        if not self.path.startswith("/resolve"):
            self._send(404, {"error": "not-found"})
            return
        token = self.headers.get("X-Token", "")
        if token not in TOKENS:
            self._send(401, {"error": "unauthorized"})
            return
        if not rate_ok(token):
            self._send(429, {"error": "rate-limited",
                             "retryAfter": int(RATE_WINDOW)})
            return
        try:
            n = int(self.headers.get("Content-Length", "0"))
            if n <= 0 or n > MAX_BODY:
                raise ValueError("bad body")
            data = json.loads(self.rfile.read(n).decode("utf-8"))
            url = normalize(str(data.get("url", "")))
            if not url:
                raise ValueError("bad url")
        except Exception as e:
            self._send(400, {"error": str(e)})
            return
        kind = classify(url)
        if kind == "page":
            # honest: this deployment has no authorized platform adapter installed
            self._send(501, {"kind": "page", "platform": urllib.parse.urlsplit(url).netloc,
                             "note": "no authorized adapter installed; use client-side rules"})
            return
        meta = probe(url)
        if "error" in meta:
            self._send(502, {"kind": kind, "error": meta["error"]})
            return
        self._send(200, {"kind": meta.get("kind", kind), "url": meta.get("finalUrl"),
                         "meta": meta})

    def log_message(self, fmt, *args):
        # §15: no URLs, no bodies — only the event line, without arguments
        pass


def main():
    import os
    global TOKENS, RATE_LIMIT
    env_t = os.environ.get("AURORA_TOKENS")
    if env_t:
        TOKENS = {t.strip() for t in env_t.split(",") if t.strip()}
    rl = os.environ.get("AURORA_RATE")
    if rl:
        try:
            RATE_LIMIT = int(rl)
        except Exception:
            pass
    port = int(os.environ.get("AURORA_PORT", "8787"))
    srv = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    print(VERSION, "listening on", port, flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
