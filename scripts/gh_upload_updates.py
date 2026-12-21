#!/usr/bin/env python3
"""Uploads the Boooo update-server files to a GitHub public repo via the REST API.

Usage:
  export GH_TOKEN=<fine-grained token scoped to this repo, Contents: Read/Write>
  python3 scripts/gh_upload_updates.py OWNER REPO [--branch main]
          [--code 14 --name 3.2 --changelog "..."]

Uploads dist files: Boooo.apk, update.json (built here with the raw URL +
sha256 + size), index.html. Then verifies the raw URLs byte-for-byte.
The token is never printed and never written to any deliverable.
"""
import argparse
import base64
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path("/home/z/my-project")
DIST = ROOT / "apps" / "boooo-updates" / ".zcode-site" / "stage" / "dist"
TOKEN_FILE = ROOT / "apps" / "boooo-updates" / ".gh_token"
API = "https://api.github.com"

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
    ap.add_argument("--code", type=int, default=14)
    ap.add_argument("--name", default="3.2")
    ap.add_argument("--changelog", default=CHANGELOG_DEFAULT)
    args = ap.parse_args()
    token = load_token()
    raw_base = f"https://raw.githubusercontent.com/{args.owner}/{args.repo}/{args.branch}"

    # 1) repo must exist and be PUBLIC (the app fetches without auth)
    st, info = api("GET", f"/repos/{args.owner}/{args.repo}", token)
    if st != 200:
        sys.exit(f"repo not found or token lacks access (HTTP {st}) — create it first, public")
    if info.get("private"):
        sys.exit("repo is PRIVATE — the app cannot fetch update.json without a token. "
                 "Switch it to public in GitHub settings and retry.")
    print(f"repo OK: {info['full_name']} (public)")

    # 2) build update.json against the raw APK URL
    apk = DIST / "Boooo.apk"
    data = apk.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    manifest = {
        "versionCode": args.code,
        "versionName": args.name,
        "apkUrl": f"{raw_base}/Boooo.apk",
        "sha256": digest,
        "size": len(data),
        "changelog": args.changelog,
        "publishedAt": "2026-12-21",
    }
    (DIST / "update.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2),
                                      encoding="utf-8")

    # 3) upload the three files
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

    # 4) verify raw URLs serve the exact bytes (token-free, like the app)
    for name, expect in [("Boooo.apk", data),
                         ("update.json", (DIST / "update.json").read_bytes())]:
        req = urllib.request.Request(f"{raw_base}/{name}")
        req.add_header("User-Agent", "boooo-uploader")
        with urllib.request.urlopen(req, timeout=30) as r:
            got = r.read()
        print(("PASS " if got == expect else "FAIL ") + f"raw fetch {name} ({len(got)} bytes)")

    print("\nUPDATE_URL for the app (v3.2 build):")
    print(f"{raw_base}/update.json")
    print("done — press the in-app button after installing v3.2 once.")


if __name__ == "__main__":
    main()
