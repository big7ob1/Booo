#!/usr/bin/env python3
"""Pushes the full Boooo project to the public GitHub repo (big7ob1/Boooo).

Layout pushed:
  /Boooo.apk           latest signed APK (update server file)
  /update.json         manifest consumed by the in-app updater (SHA-256 + size)
  /index.html          human landing page for manual install
  /README.md           bilingual project readme
  /source/**           full Android app source (no build artifacts)
  /scripts/**          build + tooling scripts (no secrets, no keystore)

Token is read from apps/boooo-updates/.gh_token (chmod 600) or GH_TOKEN env.
Every upload is a single-file Contents API commit; raw URLs are verified
byte-for-byte at the end without the token (exactly like the app fetches).
"""
import base64
import hashlib
import json
import pathlib
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path("/home/z/my-project")
PROJ = ROOT / "apps" / "VideoSaver"
DIST = ROOT / "apps" / "boooo-updates" / ".zcode-site" / "stage" / "dist"
TOKEN_FILE = ROOT / "apps" / "boooo-updates" / ".gh_token"
API = "https://api.github.com"
OWNER, REPO, BRANCH = "big7ob1", "Booo", "main"

VERSION_CODE, VERSION_NAME = 36, "7.0"
CHANGELOG = ("v7.0 — Aurora Ultra / HyperDownload Engine 3.0: محرك نقل متوازي "
             "بتقسيم chunks مع استكمال ذكي (ETag/Last-Modified) بعد أي انقطاع، "
             "مركز تنزيلات حي بالسرعة والوقت المتبقي وإيقاف/استكمال/إعادة لكل "
             "مهمة، قاعدة مهام SQLite مع سجل كامل، دعم HLS وDASH للروابط "
             "المباشرة، سياسة إعادة محاولة ذكية تحترم Retry-After وتوقف عند "
             "الرابط المنتهي بدل التكرار اللانهائي، Aurora Cloud Resolver "
             "اختياري بحماية SSRF وتوكن، و32 اختبار آلي أخضر — كل شيء على "
             "جهازك وبنفس الخصوصية. ")
PUBLISHED_AT = "2026-12-27"
SKIP_SCRIPTS = {"gh_push_repo.py", "gh_upload_updates.py", "keystore.jks"}
SCRIPT_UPLOADS = ["build_apk.sh", "gen_icons.py", "make_update_stage.py",
                  "test_update_protocol.py", "gh_upload_updates.py",
                  "check_contracts.py", "aurora_gen_drawables.py"]

INDEX_TMPL = """<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Boooo — سيرفر التحديثات</title>
<style>
  :root {{ --bg:#0b1020; --card:#131a2e; --line:#24304d; --ink:#eef2ff; --mut:#8fa3bf; }}
  * {{ box-sizing: border-box; margin: 0; padding: 0; }}
  body {{ background: radial-gradient(1200px 600px at 80% -10%, #1d2a52 0%, var(--bg) 55%) fixed, var(--bg);
         color: var(--ink); font-family: system-ui, -apple-system, "Segoe UI", Tahoma, sans-serif;
         min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 24px 16px; }}
  .card {{ width: 100%; max-width: 560px; background: rgba(19,26,46,.85); border: 1px solid var(--line);
          border-radius: 22px; padding: clamp(20px, 5vw, 36px); box-shadow: 0 20px 60px rgba(0,0,0,.45); }}
  .logo {{ width: clamp(56px, 14vw, 72px); height: clamp(56px, 14vw, 72px); border-radius: 20px;
          background: linear-gradient(135deg, #2563eb, #8b5cf6); display: flex; align-items: center;
          justify-content: center; font-size: clamp(26px, 7vw, 34px); font-weight: 800; margin-inline: auto; }}
  h1 {{ text-align: center; font-size: clamp(22px, 6vw, 30px); margin-top: 14px; }}
  .sub {{ text-align: center; color: var(--mut); font-size: clamp(13px, 3.6vw, 15px); margin-top: 6px; }}
  .badge {{ display: inline-block; background: rgba(37,99,235,.18); border: 1px solid #2c4a86; color:#9fc2ff;
           border-radius: 999px; padding: 6px 14px; font-size: 13px; margin: 14px auto 0; }}
  .center {{ text-align: center; }}
  .row {{ display: flex; justify-content: space-between; gap: 12px; border-top: 1px solid var(--line);
         padding: 12px 2px; font-size: 14px; flex-wrap: wrap; }}
  .row span:first-child {{ color: var(--mut); }}
  .btn {{ display: block; text-align: center; text-decoration: none; color: #fff; font-weight: 700;
         font-size: clamp(15px, 4.2vw, 17px); background: linear-gradient(135deg, #2563eb, #4f46e5);
         border-radius: 16px; padding: 14px 18px; margin-top: 18px; }}
  .btn:active {{ transform: scale(.98); }}
  .note {{ color: var(--mut); font-size: 12.5px; line-height: 1.7; margin-top: 14px; }}
</style>
</head>
<body>
  <main class="card">
    <div class="logo">B</div>
    <h1>Boooo</h1>
    <p class="sub">سيرفر تحديثات التطبيق الرسمي — مستضاف على GitHub</p>
    <div class="center"><span class="badge">أحدث نسخة: v{vname} ({vcode})</span></div>
    <div style="margin-top:18px">
      <div class="row"><span>تاريخ النشر</span><span>{date}</span></div>
      <div class="row"><span>حجم الملف</span><span>{mb} MB</span></div>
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

README = """# Boooo 🫧

تطبيق أندرويد لتحميل الفيديو من المنصات الاجتماعية عبر **فقاعة عائمة** دائمة على الشاشة:
اسحبها، اضغط عليها، الصق الرابط — التطبيق يتعرّف على المنصة ويحمل الفيديو بجودة متوافقة
مع واتساب (MP4 / H.264 + AAC) ويرسل إشعار عند الانتهاء مع زر مشاركة مباشر.

**المصمم والمطور:** محمود صوان — +201091232230 (اتصال مباشر وواتساب من صفحة المصمم داخل التطبيق).

---

## 🔄 نظام التحديث الذاتي (بدون ملفات يدوية)

| الملف | الوظيفة |
|---|---|
| [`update.json`](update.json) | بيانات أحدث إصدار: رقم النسخة، رابط APK، SHA-256، الحجم، سجل التغييرات |
| [`Boooo.apk`](Boooo.apk) | أحدث APK موقّع — نفس الملف الذي يجرّه التحديث التلقائي |
| [`index.html`](index.html) | صفحة إنسان للتثبيت اليدوي مرة واحدة عند الحاجة |

التطبيق يفحص `update.json` من زر **«البحث عن تحديثات»** في الإعدادات، يقارن
`versionCode`، ينزّل الـAPK إلى مجلد خاص، يتحقق من بصمة **SHA-256**، ثم يفتح
المثبت النظامي — كل ده من جوه التطبيق بضغطة واحدة.

> هذه الصفحة (`raw.githubusercontent.com`) هي المصدر الرسمي للتحديثات — دومًا متاح ودون انقطاع.

## 📁 هيكل المستودع

```
├── Boooo.apk            ← أحدث نسخة موقّعة (سيرفر التحديث)
├── update.json          ← ملف الإصدار الذي يقرأه التطبيق
├── index.html           ← صفحة التحميل اليدوي
├── source/              ← الكود المصدري الكامل (Java، بدون Gradle)
│   ├── AndroidManifest.xml
│   ├── java/zs/videosaver/   (16 ملفًا: المحرك، الخدمات، الواجهات، مكتبة الملفات)
│   └── res/                  (واجهات، ألوان، نصوص عربية/إنجليزية، أيقونات)
└── scripts/             ← سكربتات البناء والأدوات (بدون أي أسرار)
```

## 🔐 ملاحظات أمنية

- `update.json` يتضمن **SHA-256** — التطبيق يرفض أي ملف تحديث غير مطابق.
- مفتاح التوقيع (`keystore.jks`) **غير منشور** في هذا المستودع عمدًا — يبقى محفوظًا لدى المطور.
- سكربتات الرفع تقرأ الـtoken من ملف محلي بصلاحيات 600 ولا تُطبع أبدًا.

## 🛠 البناء محليًا (بدون Gradle)

```bash
bash scripts/build_apk.sh   # aapt2 → javac → d8 → zipalign → apksigner
```

---
© محمود صوان — +201091232230
"""


def load_token() -> str:
    tok = os.environ.get("GH_TOKEN", "").strip()
    if tok:
        return tok
    if TOKEN_FILE.exists():
        return TOKEN_FILE.read_text().strip()
    sys.exit("no token found")


def api(method, path, token, payload=None, raw=False):
    req = urllib.request.Request(API + path, method=method)
    req.add_header("Authorization", "Bearer " + token)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "boooo-repo-push")
    data = None
    if payload is not None:
        data = json.dumps(payload).encode()
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, data) as r:
            body = r.read()
            return r.status, (body if raw else json.loads(body or b"{}"))
    except urllib.error.HTTPError as e:
        body = e.read() or b"{}"
        try:
            return e.code, json.loads(body)
        except Exception:
            return e.code, {"raw": body.decode(errors="replace")}


def put_file(token, path, local: Path, tag: str):
    b64 = base64.b64encode(local.read_bytes()).decode()
    st, cur = api("GET", f"/repos/{OWNER}/{REPO}/contents/{path}?ref={BRANCH}", token)
    payload = {"message": f"boooo {tag}: {path}", "content": b64, "branch": BRANCH}
    if st == 200 and isinstance(cur, dict) and cur.get("sha"):
        payload["sha"] = cur["sha"]
    st, res = api("PUT", f"/repos/{OWNER}/{REPO}/contents/{path}", token, payload)
    ok = st in (200, 201)
    print(("PASS " if ok else "FAIL ") + f"{path} ({local.stat().st_size}B, HTTP {st})"
          + ("" if ok else f" {json.dumps(res)[:160]}"))
    return ok


def collect_source_files():
    out = []
    for base, dirs, files in os.walk(PROJ):
        dirs[:] = [d for d in dirs if d not in ("build", ".git")]
        for f in files:
            p = Path(base) / f
            rel = p.relative_to(PROJ)
            out.append((rel.as_posix(), p))
    return sorted(out)


def main():
    token = load_token()
    st, info = api("GET", f"/repos/{OWNER}/{REPO}", token)
    if st != 200:
        sys.exit(f"repo not reachable (HTTP {st})")
    if info.get("private"):
        sys.exit("repo is PRIVATE — switch to public and retry")
    print(f"repo OK: {info['full_name']} (public)")

    apk = ROOT / "download" / "Boooo.apk"
    data = apk.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    mb = f"{len(data)/1048576:.2f}"

    manifest = {
        "versionCode": VERSION_CODE,
        "versionName": VERSION_NAME,
        "apkUrl": f"https://raw.githubusercontent.com/{OWNER}/{REPO}/{BRANCH}/Boooo.apk",
        "sha256": digest,
        "size": len(data),
        "changelog": CHANGELOG,
        "publishedAt": PUBLISHED_AT,
    }
    dist = DIST
    dist.mkdir(parents=True, exist_ok=True)
    (dist / "Boooo.apk").write_bytes(data)
    (dist / "update.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2),
                                      encoding="utf-8")
    (dist / "index.html").write_text(INDEX_TMPL.format(
        vname=VERSION_NAME, vcode=VERSION_CODE, date=PUBLISHED_AT, mb=mb), encoding="utf-8")

    # readme at project root for the script to push
    (ROOT / "apps" / "boooo-updates" / "README_repo.md").write_text(README, encoding="utf-8")

    fails = []
    # v6.5: the OTA platform rules live next to update.json — the app pulls
    # them every 6 hours, so upstream breakage is fixed by editing this file
    rules_src = pathlib.Path(__file__).resolve().parents[1].joinpath(
        "apps/VideoSaver/assets/rules.json")
    (dist / "rules.json").write_text(rules_src.read_text(encoding="utf-8"),
                                     encoding="utf-8")
    for name, tag in [("Boooo.apk", "update server"), ("update.json", "update server"),
                      ("rules.json", "update server"),
                      ("index.html", "update server")]:
        if not put_file(token, name, dist / name, tag):
            fails.append(name)

    readme_local = ROOT / "apps" / "boooo-updates" / "README_repo.md"
    if not put_file(token, "README.md", readme_local, "docs"):
        fails.append("README.md")

    n_src = 0
    for rel, p in collect_source_files():
        if not put_file(token, f"source/{rel}", p, "source"):
            fails.append(f"source/{rel}")
        n_src += 1
    print(f"source files pushed: {n_src}")

    for name in SCRIPT_UPLOADS:
        if not put_file(token, f"scripts/{name}", ROOT / "scripts" / name, "scripts"):
            fails.append(f"scripts/{name}")
    # the uploader scripts themselves (no secrets inside — they read the token from a local file)
    for name in ["gh_upload_updates.py", "gh_push_repo.py"]:
        if (ROOT / "scripts" / name).exists():
            if not put_file(token, f"scripts/{name}", ROOT / "scripts" / name, "scripts"):
                fails.append(f"scripts/{name}")

    if fails:
        sys.exit(f"FAILED uploads: {fails}")

    # byte-for-byte verification, token-free (like the app)
    for name, expect in [("Boooo.apk", data),
                         ("update.json", (dist / "update.json").read_bytes())]:
        req = urllib.request.Request(f"https://raw.githubusercontent.com/{OWNER}/{REPO}/{BRANCH}/{name}")
        req.add_header("User-Agent", "boooo-verify")
        with urllib.request.urlopen(req, timeout=60) as r:
            got = r.read()
        print(("PASS " if got == expect else "FAIL ") + f"raw fetch {name} ({len(got)} bytes)")

    print(f"\nUPDATE_URL: https://raw.githubusercontent.com/{OWNER}/{REPO}/{BRANCH}/update.json")
    print("done — v{} (code {}) is live on GitHub.".format(VERSION_NAME, VERSION_CODE))


if __name__ == "__main__":
    main()
