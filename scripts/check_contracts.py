#!/usr/bin/env python3
"""Contract check for the Boooo redesign: every R.id/R.drawable/R.string
referenced from Java must exist in the resources — same rule the compiler
enforces, run before building."""
import re, sys, pathlib

BASE = pathlib.Path("/home/z/my-project/apps/VideoSaver")
JAVA = list(BASE.glob("java/zs/videosaver/*.java"))
LAYOUTS = list((BASE / "res/layout").glob("*.xml"))
DRAWABLES = {p.stem for p in (BASE / "res/drawable").glob("*.xml")}
DRAWABLES |= {p.stem for p in (BASE / "res/drawable-nodpi").glob("*") if p.is_file()}
STRINGS = set(re.findall(r'<string name="([^"]+)"',
                         (BASE / "res/values/strings.xml").read_text(encoding="utf-8")))
# v5.0: per-feature string catalogs (zz_strings_*.xml in values + values-en)
for sf in list((BASE / "res/values").glob("zz_strings_*.xml")) \
        + list((BASE / "res/values-en").glob("zz_strings_*.xml")):
    STRINGS |= set(re.findall(r'<string name="([^"]+)"', sf.read_text(encoding="utf-8")))

ok = True
for jf in JAVA:
    src = jf.read_text(encoding="utf-8")
    for kind, pool in (("R.id.", None), ("R.drawable.", DRAWABLES), ("R.string.", STRINGS)):
        for ref in set(re.findall(r"(?<!android\.)" + re.escape(kind) + r"(\w+)", src)):
            if kind == "R.id.":
                defined = set()
                for lf in LAYOUTS:
                    defined |= set(re.findall(r'@\+id/(\w+)', lf.read_text(encoding="utf-8")))
                if ref not in defined:
                    print(f"MISSING {kind}{ref}  (used in {jf.name})"); ok = False
            elif ref not in pool:
                print(f"MISSING {kind}{ref}  (used in {jf.name})"); ok = False

# layout -> drawable refs must exist too
for lf in LAYOUTS:
    for ref in set(re.findall(r'@drawable/(\w+)', lf.read_text(encoding="utf-8"))):
        if ref not in DRAWABLES:
            print(f"MISSING drawable @{ref}  (used in {lf.name})"); ok = False

print("CONTRACTS OK" if ok else "CONTRACTS FAILED")
sys.exit(0 if ok else 1)
