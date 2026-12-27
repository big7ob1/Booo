# Aurora Cloud Resolver — Deployment Guide (§8/§19-10)

Optional companion backend for Boooo – Aurora Ultra (HyperDownload 3.0).
The app works **fully offline** without it; when the user enables it in
Settings (URL + token), the extraction router may consult it for direct
media/HLS/DASH classification. Platform-page extraction stays on the
client's rule engine — this backend never proxies video bodies.

## 1. What it provides

| Endpoint | Purpose |
|---|---|
| `GET /health` | liveness + version + rate-limit info |
| `POST /resolve` | classify a URL (direct/hls/dash), safe metadata probe; `501` for platform pages (no adapter installed) |

Security (§8/§15): token auth (`X-Token`), per-token rate limiting
(30 req/min default), SSRF prevention (private/loopback/CGNAT/ULA targets
refused), redirect cap (3), no URL or body logging, stdlib-only.

## 2. Run on a VM (Debian/Ubuntu, systemd)

```bash
# 1) copy the file
scp cloud/aurora_resolver.py root@your-server:/opt/aurora/

# 2) create the service (replace the token with a long random value)
cat >/etc/systemd/system/aurora-resolver.service <<'UNIT'
[Unit]
Description=Aurora Cloud Resolver
After=network-online.target

[Service]
ExecStart=/usr/bin/python3 /opt/aurora/aurora_resolver.py
Environment=AURORA_PORT=8787
Environment=AURORA_TOKENS=REPLACE-WITH-LONG-RANDOM-TOKEN
Environment=AURORA_RATE=30
Restart=always
RestartSec=3
User=www-data
NoNewPrivileges=yes
ProtectSystem=strict
ReadWritePaths=/opt/aurora

[Install]
WantedBy=multi-user.target
UNIT

systemctl daemon-reload && systemctl enable --now aurora-resolver
curl -s http://127.0.0.1:8787/health
```

## 3. TLS with Caddy (the client requires https)

```
aurora.example.com {
    reverse_proxy 127.0.0.1:8787
}
```

`systemctl reload caddy` — done: `https://aurora.example.com/health`.

## 4. Alternatives

Any host that runs a Python 3 script with an open TCP port works
(Fly.io `fly launch --no-deploy` with a Dockerfile `CMD python3 aurora_resolver.py`,
Railway, or a plain screen session for testing).

## 5. Configure the client

Boooo → الإعدادات → بطاقة «Aurora Cloud Resolver (اختياري)»:
1. فعّل المفتاح.
2. أدخل الرابط `https://aurora.example.com` والتوكن.
3. اضغط «اختبار الاتصال» — يجب أن تظهر «الاتصال سليم ✅».

Rotating tokens: update `AURORA_TOKENS` on the server, then the token in the
app. Nothing else to migrate.
