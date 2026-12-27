#!/bin/bash
# Manual APK build for VideoSaver (no Gradle): aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner
set -e
cd /home/z/my-project
ROOT=/home/z/my-project/android-tools
BT=$ROOT/bt35_tmp/android-15
PLAT=$ROOT/platforms/android.jar
# v6.3: the bundled JDK lost its server JVM after a sandbox recycle —
# prefer the system JDK 21 when the bundled one cannot run javac
JDK=$ROOT/jdk/bin
if [ ! -f "$ROOT/jdk/lib/server/libjvm.so" ]; then
    JDK=/usr/lib/jvm/java-21-openjdk-amd64/bin
fi
PROJ=/home/z/my-project/apps/VideoSaver
OUT=$PROJ/build
KS=/home/z/my-project/scripts/keystore.jks
FINAL=/home/z/my-project/download/Boooo.apk

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir "$PROJ/res" -o "$OUT/res.zip"

echo "== aapt2 link =="
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLAT" \
  --manifest "$PROJ/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 39 --version-name 7.1.2 \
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
import zipfile, sys, shutil
apk = "/home/z/my-project/apps/VideoSaver/build/base.apk"
zin = zipfile.ZipFile(apk)
info = zin.getinfo("resources.arsc")
if info.compress_type != 0:
    tmp = apk + ".tmp"
    with zipfile.ZipFile(tmp, "w") as zout:
        for item in zin.infolist():
            data = zin.read(item.filename)
            ct = 0 if item.filename == "resources.arsc" else zipfile.ZIP_DEFLATED
            zout.writestr(zipfile.ZipInfo(item.filename, item.date_time), data, ct, 0o600 if False else None)
    zin.close()
    shutil.move(tmp, apk)
    print("resources.arsc rewritten as STORED")
else:
    print("resources.arsc already STORED")
PYEOF

echo "== zipalign =="
"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "== sign =="
if [ ! -f "$KS" ]; then
  "$JDK/keytool" -genkeypair -keystore "$KS" -alias videosaver -keyalg RSA -keysize 2048 \
    -validity 10950 -storepass videosaver2026 -keypass videosaver2026 \
    -dname "CN=VideoSaver, OU=Personal, O=ZS, L=Cairo, C=EG" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:videosaver2026 --key-pass pass:videosaver2026 \
  --out "$FINAL" "$OUT/aligned.apk"
"$BT/apksigner" verify "$FINAL" && echo "SIGN_OK"
ls -la "$FINAL"
