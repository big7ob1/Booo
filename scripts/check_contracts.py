#!/usr/bin/env python3
"""Contract check for the Boooo redesign: every R.id/R.drawable/R.string/R.mipmap
and @drawable/@string/@mipmap reference from Java, layouts, the manifest and
drawable XMLs must exist in the resources — same rule the compiler enforces,
run before building.

Phase 2 hardening:
  - scans java/** recursively (the engine/ subpackage was previously skipped)
  - validates @string/… used inside layouts and the manifest
  - validates @mipmap/… launcher icon references
  - validates @drawable/… used inside drawable XML selectors/layer-lists
  - drawables pool now includes every file in drawable* dirs (png/xml), not just xml
This checker caught the sandbox-recycle loss of 29 resource files during the
v7.1.3 recovery — keep it in the release preflight.
"""
import re, sys, pathlib

BASE = pathlib.Path("/home/z/my-project/apps/VideoSaver")
JAVA = list(BASE.glob("java/**/*.java"))
LAYOUTS = list((BASE / "res/layout").glob("*.xml"))
MANIFEST = BASE / "AndroidManifest.xml"

DRAWABLES = set()
for d in BASE.glob("res/drawable*"):
    if d.is_dir():
        DRAWABLES |= {p.stem for p in d.iterdir() if p.is_file()}
MIPMAPS = set()
for d in BASE.glob("res/mipmap*"):
    if d.is_dir():
        MIPMAPS |= {p.stem for p in d.iterdir() if p.is_file()}

STRINGS = set()
for vf in list((BASE / "res/values").glob("*.xml")) + list((BASE / "res/values-en").glob("*.xml")):
    STRINGS |= set(re.findall(r'<string name="([^"]+)"', vf.read_text(encoding="utf-8")))

ok = True
for jf in JAVA:
    src = jf.read_text(encoding="utf-8")
    for kind, pool in (("R.id.", None), ("R.drawable.", DRAWABLES),
                       ("R.string.", STRINGS), ("R.mipmap.", MIPMAPS)):
        for ref in set(re.findall(r"(?<!android\.)" + re.escape(kind) + r"(\w+)", src)):
            if kind == "R.id.":
                defined = set()
                for lf in LAYOUTS:
                    defined |= set(re.findall(r'@\+id/(\w+)', lf.read_text(encoding="utf-8")))
                if ref not in defined:
                    print(f"MISSING {kind}{ref}  (used in {jf.name})"); ok = False
            elif ref not in pool:
                print(f"MISSING {kind}{ref}  (used in {jf.name})"); ok = False

# layout + manifest resource refs must resolve
xml_sources = [(lf.name, lf.read_text(encoding="utf-8")) for lf in LAYOUTS]
xml_sources.append(("AndroidManifest.xml", MANIFEST.read_text(encoding="utf-8")))
for name, src in xml_sources:
    for ref in set(re.findall(r'@drawable/(\w+)', src)):
        if ref not in DRAWABLES:
            print(f"MISSING drawable @{ref}  (used in {name})"); ok = False
    for ref in set(re.findall(r'@mipmap/(\w+)', src)):
        if ref not in MIPMAPS:
            print(f"MISSING mipmap @{ref}  (used in {name})"); ok = False
    for ref in set(re.findall(r'@string/(\w+)', src)):
        if ref not in STRINGS:
            print(f"MISSING string @{ref}  (used in {name})"); ok = False

# drawable XMLs referencing other drawables (selectors, layer-lists, insets)
for df in BASE.glob("res/drawable*/*.xml"):
    for ref in set(re.findall(r'@drawable/(\w+)', df.read_text(encoding="utf-8"))):
        if ref not in DRAWABLES:
            print(f"MISSING drawable @{ref}  (used in {df.name})"); ok = False

print("CONTRACTS OK" if ok else "CONTRACTS FAILED")
sys.exit(0 if ok else 1)
