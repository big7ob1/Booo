#!/usr/bin/env python3
"""Uploads the Boooo update-server files to a GitHub public repo via the REST API.

HARDENED (Phase 2):
  - versionCode/versionName are read from AndroidManifest.xml; --code/--name, if given,
    must MATCH the manifest (the old default of code=14 was a rollback trap)
  - refuses to upload an unsigned APK (apksigner verify) and pins the signer certificate
  - rollback guard against the live update.json (new versionCode must be greater)
  - staged update.json is re-read and its sha256 verified against the APK bytes
  - --preflight-only runs every validation and exits without uploading

Usage:
  python3 scripts/gh_upload_updates.py OWNER REPO [--branch main] [--changelog "..."]
          [--date YYYY-MM-DD] [--preflight-only]

The token is never printed and never written to any deliverable.
"""
import argparse
import base64
import datetime
import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path("/home/z/my-project")
PROJ = ROOT / "apps" / "VideoSaver"
DIST = ROOT / "apps" / "boooo-updates" / ".zcode-site" / "stage" / "dist"
TOKEN_FILE = ROOT / "apps" / "boooo-updates" / ".gh_token"
API = "https://api.github.com"
BT = ROOT / "android-tools" / "bt35_tmp" / "android-15"

# Certificate of the live v7.1.x release (audit-verified) — OTA chain protection.
RELEASE_CERT_SHA256 = "CB2BA1B1D7A7A26F84EBFDD737696F1540FC92013790DD99420CB66AAA2AB7AB"  # apksigner prints plain hex

CHANGELOG_DEFAULT = ("زر البحث عن تحديثات في الإعدادات: فحص وتنزيل وتثبيت النسخة "
                     "الجديدة من جوه التطبيق، مع تحقق SHA-256 من سلامة الملف.")


def load_token() -> str:
    tok = os.environ.get("GH_TOKEN", "").strip()
    if tok:
        return tok
    if TOKEN_FILE.exists():
        return TOKEN_FILE.read_text().strip()
    sys.exit("no token: export GH_TOKEN=... or save it in " + str(TOKEN_FILE))


def api(method: str, path: str, token: str, payload=None):
    req = urllib.request.Request(API + path, method=method)
    req.add_header("Authorization", "Bearer " + token)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "boooo-uploader")
    data = None
    if payload is not None:
        data = json.dumps(payload).encode()
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, data) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        body = e.read() or b"{}"
        try:
            return e.code, json.loads(body)
        except Exception:
            return e.code, {"raw": body.decode(errors="replace")}


def fail(msg):
    print("ABORT:", msg)
    sys.exit(1)


def gate(ok, label, detail=""):
    print(("PASS " if ok else "FAIL ") + label + (f" — {detail}" if detail else ""))
    if not ok:
        fail(label)


def put_file(token, owner, repo, branch, path, local: Path):
    b64 = base64.b64encode(local.read_bytes()).decode()
    st, cur = api("GET", f"/repos/{owner}/{repo}/contents/{path}?ref={branch}", token)
    payload = {"message": "boooo update server: " + path, "content": b64, "branch": branch}
    if st == 200 and isinstance(cur, dict) and cur.get("sha"):
        payload["sha"] = cur["sha"]
    st, res = api("PUT", f"/repos/{owner}/{repo}/contents/{path}", token, payload)
    return st, res


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("owner")
    ap.add_argument("repo")
    ap.add_argument("--branch", default="main")
    ap.add_argument("--code", type=int, default=None, help="must match AndroidManifest.xml")
    ap.add_argument("--name", default=None, help="must match AndroidManifest.xml")
    ap.add_argument("--changelog", default=CHANGELOG_DEFAULT)
    ap.add_argument("--date", default=datetime.date.today().isoformat())
    ap.add_argument("--preflight-only", action="store_true")
    args = ap.parse_args()

    # 1) version from the manifest — the single source of truth
    txt = (PROJ / "AndroidManifest.xml").read_text(encoding="utf-8")
    m = re.search(r'android:versionCode="(\d+)"', txt)
    n = re.search(r'android:versionName="([^"]+)"', txt)
    gate(bool(m and n), "version readable from AndroidManifest.xml")
    vcode, vname = int(m.group(1)), n.group(1)
    if args.code is not None and args.code != vcode:
        fail(f"--code {args.code} contradicts AndroidManifest.xml versionCode {vcode}")
    if args.name is not None and args.name != vname:
        fail(f"--name {args.name} contradicts AndroidManifest.xml versionName {vname}")
    print(f"PASS version from manifest: {vname} ({vcode})")

    # 2) the APK must exist, be signed, and carry the pinned release certificate
    apk = DIST / "Boooo.apk"
    gate(apk.exists(), "staged APK exists", str(apk))
    r = subprocess.run([str(BT / "apksigner"), "verify", str(apk)], capture_output=True, text=True)
    gate(r.returncode == 0, "staged APK signature valid", (r.stderr or r.stdout).strip()[:120])
    certs = subprocess.run([str(BT / "apksigner"), "verify", "--print-certs", str(apk)],
                           capture_output=True, text=True).stdout
    cert = next(iter(re.findall(r"certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", certs)), "").upper()
    gate(cert == RELEASE_CERT_SHA256, "signer certificate pinned", cert or "no cert")

    # 3) APK badging must match the manifest version
    badging = subprocess.run([str(BT / "aapt2"), "dump", "badging", str(apk)],
                             capture_output=True, text=True).stdout
    b = re.search(r"versionCode='(\d+)' versionName='([^']+)'", badging)
    gate(bool(b) and int(b.group(1)) == vcode and b.group(2) == vname,
         "APK badging == manifest version",
         f"apk={b.group(2)}/{b.group(1)}" if b else "unreadable")

    # 4) rollback guard against the live server
    raw_base = f"https://raw.githubusercontent.com/{args.owner}/{args.repo}/{args.branch}"
    try:
        with urllib.request.urlopen(f"{raw_base}/update.json", timeout=60) as r:
            live = json.loads(r.read())
        gate(vcode > int(live.get("versionCode", 0)), "no version rollback",
             f"live={live.get('versionCode')} new={vcode}")
    except Exception as e:
        fail(f"cannot fetch live update.json ({e}) — refusing to publish blind")

    if args.preflight_only:
        print("\nPREFLIGHT OK — nothing was uploaded.")
        return

    token = load_token()
    # 5) repo must exist and be PUBLIC (the app fetches without auth)
    st, info = api("GET", f"/repos/{args.owner}/{args.repo}", token)
    if st != 200:
        sys.exit(f"repo not found or token lacks access (HTTP {st}) — create it first, public")
    if info.get("private"):
        sys.exit("repo is PRIVATE — the app cannot fetch update.json without a token. "
                 "Switch it to public in GitHub settings and retry.")
    print(f"repo OK: {info['full_name']} (public)")

    # 6) build update.json against the raw APK URL
    data = apk.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    manifest = {
        "versionCode": vcode,
        "versionName": vname,
        "apkUrl": f"{raw_base}/Boooo.apk",
        "sha256": digest,
        "size": len(data),
        "changelog": args.changelog,
        "publishedAt": args.date,
    }
    upd = DIST / "update.json"
    upd.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    # 7) staged update.json must describe exactly these APK bytes
    staged = json.loads(upd.read_text(encoding="utf-8"))
    gate(staged["sha256"] == digest and staged["size"] == len(data)
         and staged["versionCode"] == vcode, "staged update.json consistent with APK")

    # 8) upload the three files
    fails = []
    for name in ["Boooo.apk", "update.json", "index.html"]:
        st, res = put_file(token, args.owner, args.repo, args.branch, name, DIST / name)
        ok = st in (200, 201)
        print(("PASS " if ok else "FAIL ") + f"upload {name} (HTTP {st})"
              + ("" if ok else f" {json.dumps(res)[:200]}"))
        if not ok:
            fails.append(name)
    if fails:
        sys.exit(f"failed uploads: {fails}")

    # 9) verify raw URLs serve the exact bytes (token-free, like the app)
    for name, expect in [("Boooo.apk", data), ("update.json", upd.read_bytes())]:
        req = urllib.request.Request(f"{raw_base}/{name}")
        req.add_header("User-Agent", "boooo-uploader")
        with urllib.request.urlopen(req, timeout=30) as r:
            got = r.read()
        print(("PASS " if got == expect else "FAIL ") + f"raw fetch {name} ({len(got)} bytes)")

    print("\nUPDATE_URL for the app:")
    print(f"{raw_base}/update.json")
    print(f"done — v{vname} (code {vcode}) is live.")


if __name__ == "__main__":
    main()
