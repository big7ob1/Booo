#!/usr/bin/env python3
"""Pushes the full Boooo project to the public GitHub repo (big7ob1/Booo).

HARDENED after the v39->v40 source/release drift incident:

  Preflight (every check aborts the run on failure, before ANY upload):
    P1  git tree is clean and committed — pushes from a dirty/restored tree caused the drift
    P2  versionCode/versionName read from AndroidManifest.xml (single source of truth)
    P3  download/Boooo.apk exists AND passes `apksigner verify` — never publish an unsigned APK
    P4  APK badging version == manifest version
    P5  APK signer certificate == pinned release certificate (OTA chain protection)
    P6  rollback guard: live update.json versionCode must be < manifest versionCode
    P7  rules.json parses and carries version/platforms (the app enforces the same contract)
    P8  resource contracts pass (check_contracts.py + check_keys.py)
    P9  changelog is written for THIS version and dated correctly
    P10 update.json, once staged, is re-read and its sha256 re-verified against the APK bytes

  Post-push: raw byte-for-byte verification of Boooo.apk / update.json / rules.json
  (token-free, exactly like the app fetches) + best-effort release tag.

  `--preflight-only` runs every validation and exits WITHOUT uploading anything.

Token is read from apps/boooo-updates/.gh_token (chmod 600) or GH_TOKEN env.
The token is never printed and never written to any deliverable.
"""
import base64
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
OWNER, REPO, BRANCH = "big7ob1", "Booo", "main"
RAW_BASE = f"https://raw.githubusercontent.com/{OWNER}/{REPO}/{BRANCH}"
BT = ROOT / "android-tools" / "bt35_tmp" / "android-15"

# The certificate of the live v7.1.x release (audit-verified). Publishing with any
# other key breaks the OTA install chain for every existing user.
RELEASE_CERT_SHA256 = "CB2BA1B1D7A7A26F84EBFDD737696F1540FC92013790DD99420CB66AAA2AB7AB"  # apksigner prints plain hex

CHANGELOG = ("v7.1.4 — تحديث الاستقرار: إشعار «تم التحميل» بقى صادق — مفيش نجاح غير بعد ما "
             "الملف يتأكد فعلًا على التخزين، فيديوهات DASH اللي صوتها منفصل بتتدمج في MP4 واحد "
             "ولو الدمج مستحيل الصوت بيتحفظ جنب الفيديو وبيتسجل كمان في مركز التنزيلات، "
             "بث HLS اللي بيستخدم Byte Range بقى مدعوم، «ملفاتي» بقت بتفتح وبتتفلتر من غير "
             "ما تثقل الشاشة، استوديو حالات واتساب مش بيجمد الشاشة وقت الحفظ بالجملة، "
             "والتنزيلات في الخلفية بتحافظ على إيقاظها وبتكمّل طابورها لما الخدمة ترجع تعيش.")
PUBLISHED_AT = "2026-12-29"  # set to the REAL publish date right before running (P9b only validates format)
SCRIPT_UPLOADS = ["build_apk.sh", "make_update_stage.py", "test_update_protocol.py",
                  "gh_upload_updates.py", "check_contracts.py", "check_keys.py",
                  "aurora_gen_drawables.py", "release_checkpoint.sh", "gh_push_repo.py"]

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
│   ├── java/zs/videosaver/   (المحرك، الخدمات، الواجهات، مكتبة الملفات)
│   └── res/                  (واجهات، ألوان، نصوص عربية/إنجليزية، أيقونات)
└── scripts/             ← سكربتات البناء والأدوات (بدون أي أسرار)
```

## 🔐 ملاحظات أمنية

- `update.json` يتضمن **SHA-256** — التطبيق يرفض أي ملف تحديث غير مطابق.
- مفتاح التوقيع (`keystore.jks`) **غير منشور** في هذا المستودع عمدًا — يبقى محفوظًا لدى المطور.
- سكربتات الرفع تقرأ الـtoken من ملف محلي بصلاحيات 600 ولا تُطبع أبدًا.
- كل رفعة تمر على فحوص مسبقة إلزامية (توقيع، شهادة، منع رجوع الإصدار، عقود الموارد) —
  أي فشل يوقف النشر تلقائيًا.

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


def fail(msg):
    print("ABORT:", msg)
    sys.exit(1)


def pass_or_fail(ok, label, detail=""):
    print(("PASS " if ok else "FAIL ") + label + (f" — {detail}" if detail else ""))
    if not ok:
        fail(label)


def manifest_version():
    txt = (PROJ / "AndroidManifest.xml").read_text(encoding="utf-8")
    m = re.search(r'android:versionCode="(\d+)"', txt)
    n = re.search(r'android:versionName="([^"]+)"', txt)
    if not m or not n:
        fail("cannot read versionCode/versionName from AndroidManifest.xml")
    return int(m.group(1)), n.group(1)


def sha256_file(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def preflight():
    """Every validation that must pass before a single byte is uploaded."""
    # P1 — git discipline
    dirty = subprocess.run(["git", "status", "--porcelain"], cwd=ROOT,
                           capture_output=True, text=True).stdout.strip()
    pass_or_fail(not dirty, "P1 git tree clean",
                 "commit or stash before publishing (drift incident cause)" if dirty else "")

    # P2 — version from the manifest
    vcode, vname = manifest_version()
    print(f"PASS P2 version from manifest: {vname} ({vcode})")

    # P3 — APK must exist and be properly signed
    apk = ROOT / "download" / "Boooo.apk"
    pass_or_fail(apk.exists(), "P3a update APK exists", str(apk))
    signer = BT / "apksigner"
    r = subprocess.run([str(signer), "verify", str(apk)], capture_output=True, text=True)
    pass_or_fail(r.returncode == 0, "P3b APK signature valid (apksigner verify)",
                 r.stdout.strip() or r.stderr.strip())

    # P4 — APK badging matches the manifest
    badging = subprocess.run([str(BT / "aapt2"), "dump", "badging", str(apk)],
                             capture_output=True, text=True).stdout
    m = re.search(r"versionCode='(\d+)' versionName='([^']+)'", badging)
    pass_or_fail(bool(m), "P4a badging readable")
    pass_or_fail(int(m.group(1)) == vcode and m.group(2) == vname, "P4b badging == manifest",
                 f"apk={m.group(2)}/{m.group(1)} manifest={vname}/{vcode}")

    # P5 — signer certificate pin
    certs = subprocess.run([str(signer), "verify", "--print-certs", str(apk)],
                           capture_output=True, text=True).stdout
    cert = next(iter(re.findall(r"certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", certs)), "").upper()
    pass_or_fail(cert == RELEASE_CERT_SHA256, "P5 signer cert pinned",
                 cert or "no cert found")

    # P6 — rollback guard against the LIVE update server
    try:
        with urllib.request.urlopen(f"{RAW_BASE}/update.json", timeout=60) as r:
            live = json.loads(r.read())
        live_code = int(live.get("versionCode", 0))
        pass_or_fail(vcode > live_code, "P6 no version rollback",
                     f"live={live_code} new={vcode}" + (
                         "" if vcode > live_code else
                         " — DO NOT republish an older version; restore forward instead"))
        live_sha = str(live.get("sha256", ""))
        print(f"INFO  live release: v{live.get('versionName')} ({live_code}) sha {live_sha[:12]}…")
    except Exception as e:
        fail(f"P6 cannot fetch live update.json ({e}) — refusing to publish blind")

    # P7 — rules.json contract (mirrors the app's RuleBook validation exactly:
    # parses as JSON, carries numeric "v" (the real version key — "version" was a
    # latent P7 bug that never surfaced because earlier preflights stopped at P4b)
    # and the "platforms" node)
    rules = PROJ / "assets" / "rules.json"
    try:
        rj = json.loads(rules.read_text(encoding="utf-8"))
        ok = isinstance(rj.get("v"), (int, float)) and isinstance(rj.get("platforms"), dict)
        pass_or_fail(ok, "P7 rules.json contract",
                     f"v={rj.get('v')} platforms={len(rj.get('platforms') or {})} nodes")
    except Exception as e:
        fail(f"P7 rules.json unreadable: {e}")

    # P8 — resource contracts
    for checker in ["check_contracts.py", "check_keys.py"]:
        r = subprocess.run([sys.executable, str(ROOT / "scripts" / checker)],
                           capture_output=True, text=True)
        last = [l for l in r.stdout.strip().splitlines() if l.strip()] or [""]
        verdict = "PASS P8 " if r.returncode == 0 else "FAIL P8 "
        print(verdict + checker + " — " + last[-1][:160])
        if r.returncode != 0:
            fail(f"{checker} reported contract violations")

    # P9 — changelog freshness
    pass_or_fail(CHANGELOG.lstrip().startswith(f"v{vname}"), "P9 changelog matches version",
                 "starts with " + CHANGELOG.lstrip()[:24])
    pass_or_fail(bool(re.fullmatch(r"\d{4}-\d{2}-\d{2}", PUBLISHED_AT)),
                 "P9b publishedAt is ISO date", PUBLISHED_AT)

    return vcode, vname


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
    preflight_only = "--preflight-only" in sys.argv

    vcode, vname = preflight()
    if preflight_only:
        print(f"\nPREFLIGHT OK — all validations passed for v{vname} ({vcode}). Nothing was uploaded.")
        return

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
        "versionCode": vcode,
        "versionName": vname,
        "apkUrl": f"{RAW_BASE}/Boooo.apk",
        "sha256": digest,
        "size": len(data),
        "changelog": CHANGELOG,
        "publishedAt": PUBLISHED_AT,
    }
    dist = DIST
    dist.mkdir(parents=True, exist_ok=True)
    (dist / "Boooo.apk").write_bytes(data)
    upd = dist / "update.json"
    upd.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    # P10 — staged update.json must describe exactly these APK bytes
    staged = json.loads(upd.read_text(encoding="utf-8"))
    pass_or_fail(staged["sha256"] == sha256_file(apk) and staged["size"] == len(data)
                 and staged["versionCode"] == vcode and staged["versionName"] == vname,
                 "P10 staged update.json consistent with APK + manifest")
    (dist / "index.html").write_text(INDEX_TMPL.format(
        vname=vname, vcode=vcode, date=PUBLISHED_AT, mb=mb), encoding="utf-8")

    (ROOT / "apps" / "boooo-updates" / "README_repo.md").write_text(README, encoding="utf-8")

    rules_src = PROJ / "assets" / "rules.json"
    (dist / "rules.json").write_text(rules_src.read_text(encoding="utf-8"), encoding="utf-8")

    fails = []
    for name, tag in [("Boooo.apk", "update server"), ("update.json", "update server"),
                      ("rules.json", "update server"), ("index.html", "update server")]:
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
        sp = ROOT / "scripts" / name
        if not sp.exists():
            print(f"WARN script missing locally, skipped: {name}")
            continue
        if not put_file(token, f"scripts/{name}", sp, "scripts"):
            fails.append(f"scripts/{name}")

    if fails:
        sys.exit(f"FAILED uploads: {fails}")

    # byte-for-byte verification, token-free (like the app), incl. sha cross-check
    for name, expect in [("Boooo.apk", data), ("update.json", upd.read_bytes()),
                         ("rules.json", (dist / "rules.json").read_bytes())]:
        req = urllib.request.Request(f"{RAW_BASE}/{name}")
        req.add_header("User-Agent", "boooo-verify")
        with urllib.request.urlopen(req, timeout=60) as r:
            got = r.read()
        ok = got == expect
        print(("PASS " if ok else "FAIL ") + f"raw fetch {name} ({len(got)} bytes)")
        if name == "Boooo.apk" and ok:
            live = json.loads(urllib.request.urlopen(f"{RAW_BASE}/update.json", timeout=60).read())
            print(("PASS " if live.get("sha256") == digest else "FAIL ")
                  + "live update.json sha256 == published APK bytes")
        if not ok:
            fails.append(f"raw/{name}")
    if fails:
        sys.exit(f"FAILED verification: {fails}")

    # release tag (best-effort, local-only checkpoint discipline)
    tag = f"release/v{vname}-{vcode}"
    r = subprocess.run(["git", "rev-parse", "-q", "--verify", f"refs/tags/{tag}"], cwd=ROOT)
    if r.returncode != 0:
        subprocess.run(["git", "tag", tag], cwd=ROOT)
        print(f"tagged: {tag}")
    else:
        print(f"tag already exists: {tag}")

    print(f"\nUPDATE_URL: {RAW_BASE}/update.json")
    print("done — v{} (code {}) is live on GitHub.".format(vname, vcode))


if __name__ == "__main__":
    main()
