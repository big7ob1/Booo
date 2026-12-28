#!/usr/bin/env python3
"""Cross-check for the c_* string catalog (Phase 2 hardening).

Checks (fail = exit 1):
  - every c_* key referenced in Java/layout exists in BOTH values/ and values-en/
    (compile safety + Arabic/English parity — EN users must never fall back to Arabic)
  - format-arg counts match the getString() call sites
  - AR/EN asymmetry is reported per key
Scans ALL zz_strings_*.xml catalogs (the previous version read only zz_strings_c.xml
and reported dozens of false "missing" keys for c_cloud_*/c_set_* living in other
catalogs). Unused keys are informational only.
"""
import re, sys, pathlib
import xml.etree.ElementTree as ET

BASE = pathlib.Path("/home/z/my-project/apps/VideoSaver")
JAVA = ["SettingsActivity", "OverlayService", "DownloadService", "WatchService",
        "WatchEngine", "UpdateChecker", "ApkProvider", "Transcoder"]
paths = [f"{BASE}/java/zs/videosaver/{n}.java" for n in JAVA] \
    + [str(p) for p in (BASE / "res/layout").glob("*.xml")]


def keys_in(dirpath):
    ks = {}
    for f in sorted(pathlib.Path(dirpath).glob("zz_strings_*.xml")):
        for s in ET.parse(f).getroot():
            ks[s.get("name")] = "".join(s.itertext())
    return ks


ar = keys_in(BASE / "res" / "values")
en = keys_in(BASE / "res" / "values-en")

refs = {}
for p in paths:
    src = open(p, encoding="utf-8").read()
    for m in re.finditer(r"R\.string\.(c_[a-z0-9_]+)", src):
        refs.setdefault(m.group(1), []).append(p.split("/")[-1] + " (java)")
    for m in re.finditer(r'@string/(c_[a-z0-9_]+)"', src):
        refs.setdefault(m.group(1), []).append(p.split("/")[-1] + " (xml)")

problems = []
missing = sorted({k for k in refs if k not in ar or k not in en})
if missing:
    problems.append("missing")
asym = sorted(k for k in set(ar) | set(en) if not (k in ar and k in en))
if asym:
    problems.append("asym")


def nargs(val):
    return len(set(re.findall(r"%\d+\$", val)))


bad = []
for p in paths:
    if not p.endswith(".java"):
        continue
    src = open(p, encoding="utf-8").read()
    for m in re.finditer(r"getString\((?:this\.)?R\.string\.(c_[a-z0-9_]+)", src):
        k = m.group(1)
        i = m.end()
        depth, args = 0, 0
        while i < len(src):
            ch = src[i]
            if ch in "([{":
                depth += 1
            elif ch in ")]}":
                if depth == 0:
                    break
                depth -= 1
            elif ch == "," and depth == 0:
                args += 1
            i += 1
        if k in ar and nargs(ar[k]) != args:
            bad.append(f"{k}: resource has {nargs(ar[k])} arg(s), call passes {args} "
                       f"[{p.split('/')[-1]}]")
if bad:
    problems.append("args")

unused = sorted(k for k in ar if k not in refs)
print("keys defined:", len(ar), "(AR) /", len(en), "(EN) | keys referenced:", len(refs))
print("missing from resources:", missing or "none")
print("AR/EN asymmetry:", (asym[:12] + (["…"] if len(asym) > 12 else [])) or "none",
      f"({len(asym)} keys)" if asym else "")
print("arg-count mismatches:", bad or "none")
print("defined but never referenced (informational):", len(unused), "keys")
ok = not problems
print("KEYS OK" if ok else "KEYS FAILED")
sys.exit(0 if ok else 1)
