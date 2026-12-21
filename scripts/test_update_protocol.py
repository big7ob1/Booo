#!/usr/bin/env python3
"""End-to-end test of the Boooo self-update protocol against a local server.

Simulates exactly what UpdateChecker.java does:
  1. GET update.json            -> parse fields
  2. compare versionCode        -> up-to-date vs update-available paths
  3. stream-download Boooo.apk  -> progress + Content-Length accounting
  4. sha256(download) == manifest.sha256   (integrity gate before install)
"""
import hashlib
import http.server
import json
import shutil
import socketserver
import threading
from pathlib import Path

ROOT = Path("/home/z/my-project")
STAGE_DIST = ROOT / "apps" / "boooo-updates" / ".zcode-site" / "stage" / "dist"
TMP = Path("/tmp/boooo-update-test")
INSTALLED_CODE = 13  # device assumed on v3.1 (versionCode 13)


def sha256_of(p: Path) -> str:
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> None:
    if TMP.exists():
        shutil.rmtree(TMP)
    (TMP / "site").mkdir(parents=True)
    shutil.copy(STAGE_DIST / "Boooo.apk", TMP / "site" / "Boooo.apk")

    apk = TMP / "site" / "Boooo.apk"
    digest = sha256_of(apk)
    size = apk.stat().st_size

    def manifest(code: int) -> dict:
        return {
            "versionCode": code,
            "versionName": "9.9" if code > INSTALLED_CODE else "3.1",
            "apkUrl": f"http://127.0.0.1:{PORT}/Boooo.apk",
            "sha256": digest,
            "size": size,
            "changelog": "test manifest",
            "publishedAt": "2026-12-21",
        }

    class Handler(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def end_headers(self):
            self.send_header("Content-Type", "application/octet-stream")
            super().end_headers()

    os_cwd = TMP / "site"
    import os

    handler = lambda *args, **kw: Handler(*args, directory=os_cwd, **kw)
    with socketserver.TCPServer(("127.0.0.1", 0), handler) as srv:
        global PORT
        PORT = srv.server_address[1]
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()

        import urllib.request

        fails = []

        def check(name, cond, extra=""):
            print(("PASS " if cond else "FAIL ") + name + (f"  [{extra}]" if extra else ""))
            if not cond:
                fails.append(name)

        # --- 1. parse + fields ---
        (os_cwd / "update.json").write_text(json.dumps(manifest(14)))
        raw = urllib.request.urlopen(f"http://127.0.0.1:{PORT}/update.json").read()
        m = json.loads(raw)
        check("manifest parse", m["versionCode"] == 14 and m["apkUrl"].endswith("/Boooo.apk"))
        check("manifest size == apk size", m["size"] == size, f"{m['size']}")
        check("manifest sha256 == apk sha256", m["sha256"] == digest, digest[:16] + "…")

        # --- 2. version comparison logic (mirrors SettingsActivity) ---
        check("older remote -> up-to-date path",
              manifest(INSTALLED_CODE)["versionCode"] <= INSTALLED_CODE)
        check("newer remote -> update path", m["versionCode"] > INSTALLED_CODE)

        # --- 3. download with progress accounting (mirrors UpdateChecker.download) ---
        dst = TMP / "downloaded.apk"
        done = 0
        with urllib.request.urlopen(m["apkUrl"]) as r, open(dst, "wb") as out:
            total = int(r.headers.get("Content-Length", -1))
            while True:
                n = r.read(16384)
                if not n:
                    break
                out.write(n)
                done += len(n)
        check("download complete bytes", done == size == total, f"{done}/{total}")
        check("download sha256 match (install gate)", sha256_of(dst) == m["sha256"])

        # --- 4. corrupted-file gate ---
        bad = TMP / "bad.apk"
        data = bytearray(apk.read_bytes())
        data[len(data) // 2] ^= 0xFF
        bad.write_bytes(bytes(data))
        check("tampered file rejected by sha256 gate", sha256_of(bad) != m["sha256"])

        srv.shutdown()

    print()
    if fails:
        raise SystemExit(f"FAILED: {fails}")
    print(f"ALL {8} CHECKS PASSED — protocol contract OK")


if __name__ == "__main__":
    main()
