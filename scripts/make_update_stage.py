#!/usr/bin/env python3
"""Builds the ZCode Sites stage for the Boooo update server.

Layout (static site):
  .zcode-site/stage/start.sh            -> from site-deploy templates
  .zcode-site/stage/static-server.mjs   -> from site-deploy templates
  .zcode-site/stage/dist/Boooo.apk      -> copy of the release APK
  .zcode-site/stage/dist/update.json    -> manifest (needs --domain)
  .zcode-site/stage/dist/index.html     -> Arabic RTL landing page

Run without --domain for the first deploy (no update.json yet); run again with
--domain after the first deploy to write the final manifest and redeploy.
"""
import argparse
import hashlib
import json
import shutil
import subprocess
from pathlib import Path

ROOT = Path("/home/z/my-project")
SITE_ROOT = ROOT / "apps" / "boooo-updates"
STAGE = SITE_ROOT / ".zcode-site" / "stage"
DIST = STAGE / "dist"
TEMPLATES = ROOT / "skills" / "site-deploy" / "templates"
APK = ROOT / "download" / "Boooo.apk"

VERSION_CODE = 13
VERSION_NAME = "3.1"
CHANGELOG = ("زر البحث عن تحديثات في الإعدادات: فحص وتنزيل وتثبيت النسخة الجديدة "
             "من جوه التطبيق، مع تحقق SHA-256 من سلامة الملف قبل التثبيت.")
PUBLISHED = "2026-12-21"

INDEX_HTML = """<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Boooo — سيرفر التحديثات</title>
<style>
  :root { --bg:#0b1020; --card:#131a2e; --line:#24304d; --ink:#eef2ff; --mut:#8fa3bf; --acc:#2563eb; }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body { background: radial-gradient(1200px 600px at 80% -10%, #1d2a52 0%, var(--bg) 55%) fixed, var(--bg);
         color: var(--ink); font-family: system-ui, -apple-system, "Segoe UI", Tahoma, sans-serif;
         min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 24px 16px; }
  .card { width: 100%; max-width: 560px; background: rgba(19,26,46,.85); border: 1px solid var(--line);
          border-radius: 22px; padding: clamp(20px, 5vw, 36px); box-shadow: 0 20px 60px rgba(0,0,0,.45); }
  .logo { width: clamp(56px, 14vw, 72px); height: clamp(56px, 14vw, 72px); border-radius: 20px;
          background: linear-gradient(135deg, #2563eb, #8b5cf6); display: flex; align-items: center;
          justify-content: center; font-size: clamp(26px, 7vw, 34px); font-weight: 800; margin-inline: auto; }
  h1 { text-align: center; font-size: clamp(22px, 6vw, 30px); margin-top: 14px; }
  .sub { text-align: center; color: var(--mut); font-size: clamp(13px, 3.6vw, 15px); margin-top: 6px; }
  .badge { display: inline-block; background: rgba(37,99,235,.18); border: 1px solid #2c4a86; color:#9fc2ff;
           border-radius: 999px; padding: 6px 14px; font-size: 13px; margin: 14px auto 0; }
  .center { text-align: center; }
  .row { display: flex; justify-content: space-between; gap: 12px; border-top: 1px solid var(--line);
         padding: 12px 2px; font-size: 14px; flex-wrap: wrap; }
  .row span:first-child { color: var(--mut); }
  .btn { display: block; text-align: center; text-decoration: none; color: #fff; font-weight: 700;
         font-size: clamp(15px, 4.2vw, 17px); background: linear-gradient(135deg, #2563eb, #4f46e5);
         border-radius: 16px; padding: 14px 18px; margin-top: 18px; }
  .btn:active { transform: scale(.98); }
  .note { color: var(--mut); font-size: 12.5px; line-height: 1.7; margin-top: 14px; }
</style>
</head>
<body>
  <main class="card">
    <div class="logo">B</div>
    <h1>Boooo</h1>
    <p class="sub">سيرفر تحديثات التطبيق الرسمي</p>
    <div class="center"><span class="badge">أحدث نسخة: v__VERSION__ (__VCODE__)</span></div>
    <div style="margin-top:18px">
      <div class="row"><span>تاريخ النشر</span><span>__PUBLISHED__</span></div>
      <div class="row"><span>حجم الملف</span><span>__SIZE__</span></div>
      <div class="row"><span>تحقق السلامة</span><span>SHA-256 ✓</span></div>
    </div>
    <a class="btn" href="Boooo.apk" download>⬇ تحميل APK مباشرة</a>
    <p class="note">ده سيرفر التحديث بتاع Boooo — التطبيق نفسه بيفحص هنا من زر
    «البحث عن تحديثات» في الإعدادات، بينزّل النسخة الجديدة ويتأكد من سلامتها ويثبتها لوحده.
    الصفحة دي للتثبيت اليدوي لو احتجتها مرة واحدة.</p>
  </main>
</body>
</html>
"""


def sha256_of(p: Path) -> str:
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--domain", help="site domain from the first deploy, e.g. boooo-updates-vqkz.zcode.site")
    args = ap.parse_args()

    # fresh stage every time (never patch an old stage)
    if STAGE.exists():
        shutil.rmtree(STAGE)
    DIST.mkdir(parents=True)

    shutil.copy(TEMPLATES / "static-server.mjs", STAGE / "static-server.mjs")
    start = TEMPLATES / "static.sh"
    if not start.exists():
        # static.sh may be shipped only as documented content; write it directly
        start = None
    if start:
        shutil.copy(start, STAGE / "start.sh")
    else:
        (STAGE / "start.sh").write_text(
            '#!/usr/bin/env bash\nset -euo pipefail\ncd "$(dirname "${BASH_SOURCE[0]}")"\n'
            'SITE_DIR=dist\nexport SPA_FALLBACK=0\nexport PORT="${PORT:-3000}"\n'
            'exec node static-server.mjs "$SITE_DIR"\n', newline="\n")
    # multi-page static site: unknown paths must 404, not fall back to index
    p = STAGE / "start.sh"
    p.write_text(p.read_text().replace("SITE_DIR=dist", "SITE_DIR=dist")
                         .replace("export SPA_FALLBACK=1", "export SPA_FALLBACK=0"), newline="\n")
    if start is None:
        pass

    size = APK.stat().st_size
    digest = sha256_of(APK)
    shutil.copy(APK, DIST / "Boooo.apk")

    html = (INDEX_HTML
            .replace("__VERSION__", VERSION_NAME)
            .replace("__VCODE__", str(VERSION_CODE))
            .replace("__PUBLISHED__", PUBLISHED)
            .replace("__SIZE__", f"{size/1048576:.2f} MB"))
    (DIST / "index.html").write_text(html, encoding="utf-8")

    if args.domain:
        domain = args.domain.strip().rstrip("/")
        manifest = {
            "versionCode": VERSION_CODE,
            "versionName": VERSION_NAME,
            "apkUrl": f"https://{domain}/Boooo.apk",
            "sha256": digest,
            "size": size,
            "changelog": CHANGELOG,
            "publishedAt": PUBLISHED,
        }
        (DIST / "update.json").write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"update.json written for https://{domain}")
    else:
        print("no --domain: update.json skipped (first deploy)")

    # LF line endings for start.sh (package check requirement)
    subprocess.run(["sed", "-i", "s/\\r$//", str(STAGE / "start.sh")], check=True)
    print(f"stage ready: {STAGE}")
    print(f"apk: {size} bytes, sha256={digest}")


if __name__ == "__main__":
    main()
