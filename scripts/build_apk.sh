#!/bin/bash
# Manual APK build for VideoSaver (no Gradle): aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner
# HARDENED (Phase 2 of the v7.1.3 recovery):
#   - versionCode/versionName are read from AndroidManifest.xml (single source of truth;
#     the manifest silently overrides aapt2 flags, so hardcoded flags here were a trap)
#   - never auto-generates a keystore; signing aborts when the release keystore is missing
#   - the signer certificate is pinned (SHA-256) and verified after signing
#   - ALLOW_UNSIGNED=1 produces an explicitly unsigned parity/dev APK written to
#     Boooo-unsigned.apk — never to the update-server path download/Boooo.apk
set -e
cd /home/z/my-project
ROOT=/home/z/my-project/android-tools
BT=$ROOT/bt35_tmp/android-15
PLAT=$ROOT/platforms/android.jar
# Pick the first JDK that actually contains javac — the bundled jdk/ can be a gutted
# JRE after a sandbox recycle (bin/ without javac), and the system runtime may be JRE-only.
JDK=""
for cand in "$ROOT/jdk21-full/bin" "$ROOT/jdk/bin" /usr/lib/jvm/java-21-openjdk-amd64/bin; do
  if [ -x "$cand/javac" ]; then JDK="$cand"; break; fi
done
if [ -z "$JDK" ]; then
    echo "ABORT: no JDK with javac found (looked in android-tools/jdk21-full, jdk, system JVMs)"
    exit 1
fi
PROJ=/home/z/my-project/apps/VideoSaver
OUT=$PROJ/build
KS=${BOOOO_KS:-/home/z/my-project/scripts/keystore.jks}
KSPASS=${BOOOO_KS_PASS:-videosaver2026}
FINAL=/home/z/my-project/download/Boooo.apk
FINAL_UNSIGNED=/home/z/my-project/download/Boooo-unsigned.apk
# Certificate of the live v7.1.x release (verified against the published APK during the
# v39->v40 audit). Signing with any other key breaks the OTA install chain.
RELEASE_CERT_SHA256="CB2BA1B1D7A7A26F84EBFDD737696F1540FC92013790DD99420CB66AAA2AB7AB"

# ---- version from the manifest (the manifest overrides aapt2 flags, so this is the only safe source) ----
VCODE=$(grep -o 'android:versionCode="[0-9]*"' "$PROJ/AndroidManifest.xml" | grep -o '[0-9]*')
VNAME=$(grep -o 'android:versionName="[^"]*"' "$PROJ/AndroidManifest.xml" | cut -d'"' -f2)
[ -n "$VCODE" ] && [ -n "$VNAME" ] || { echo "ABORT: cannot read version from AndroidManifest.xml"; exit 1; }
echo "== version (from manifest): $VNAME ($VCODE) =="

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir "$PROJ/res" -o "$OUT/res.zip"

echo "== aapt2 link =="
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLAT" \
  --manifest "$PROJ/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code "$VCODE" --version-name "$VNAME" \
  -A "$PROJ/assets" \
  "$OUT/res.zip"

echo "== javac =="
find "$PROJ/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
if ! "$JDK/javac" -source 1.8 -target 1.8 -nowarn -Xlint:none \
  -classpath "$PLAT" -d "$OUT/classes" @"$OUT/sources.txt" 2>"$OUT/javac.err"; then
  echo "JAVAC FAILED:"; cat "$OUT/javac.err"; exit 1
fi
grep -vE '^(Note|warning)' "$OUT/javac.err" | head -5 || true

echo "== d8 =="
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --release --lib "$PLAT" --min-api 24 --output "$OUT/dex" @"$OUT/classes.txt"

echo "== pack dex =="
cd "$OUT/dex"
zip -q -u "$OUT/base.apk" classes.dex
# resources.arsc must be STORED (uncompressed) for targetSdk>=30
python3 - <<'PYEOF'
import zipfile, shutil
apk = "/home/z/my-project/apps/VideoSaver/build/base.apk"
zin = zipfile.ZipFile(apk)
info = zin.getinfo("resources.arsc")
if info.compress_type != 0:
    tmp = apk + ".tmp"
    with zipfile.ZipFile(tmp, "w") as zout:
        for item in zin.infolist():
            data = zin.read(item.filename)
            ct = 0 if item.filename == "resources.arsc" else zipfile.ZIP_DEFLATED
            zout.writestr(zipfile.ZipInfo(item.filename, item.date_time), data, ct)
    zin.close()
    shutil.move(tmp, apk)
    print("resources.arsc rewritten as STORED")
else:
    print("resources.arsc already STORED")
PYEOF

echo "== zipalign =="
"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
"$BT/zipalign" -c 4 "$OUT/aligned.apk" && echo "ALIGN_OK"

echo "== sign =="
if [ ! -f "$KS" ]; then
  if [ "$ALLOW_UNSIGNED" = "1" ]; then
    echo "keystore missing — ALLOW_UNSIGNED=1: UNSIGNED parity/dev build (NOT releasable)"
    cp "$OUT/aligned.apk" "$FINAL_UNSIGNED"
    echo "UNSIGNED_OK version=$VNAME code=$VCODE -> $FINAL_UNSIGNED"
    ls -la "$FINAL_UNSIGNED"
    exit 0
  fi
  echo "ABORT: release keystore missing at $KS — refusing to auto-generate."
  echo "A new key breaks the OTA update chain for every existing user."
  echo "Restore the original keystore (developer copy / backups), or run with ALLOW_UNSIGNED=1 for a parity build only."
  exit 1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
  --out "$FINAL" "$OUT/aligned.apk"
CERT=$("$BT/apksigner" verify --print-certs "$FINAL" | grep -Eo '[0-9a-fA-F]{64}' | head -1 | tr 'a-f' 'A-F')
if [ -n "$CERT" ] && [ "$CERT" != "$RELEASE_CERT_SHA256" ]; then
  if [ "$ALLOW_NEW_CERT" = "1" ]; then
    echo "WARN: signed with a NEW cert ($CERT) — local/dev use only; OTA chain broken for existing users"
  else
    echo "ABORT: signer cert $CERT does not match the pinned release cert $RELEASE_CERT_SHA256"
    echo "Never ship an APK signed with a different key — existing installs would refuse the update."
    exit 1
  fi
fi
"$BT/apksigner" verify "$FINAL" && echo "SIGN_OK"
ls -la "$FINAL"
