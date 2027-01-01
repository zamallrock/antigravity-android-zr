#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$SCRIPT_DIR/config/app.env"

TARGET_VERSION="${VERSION_NAME:-$CORE_VERSION}"
SKIP_ENV=0
KEYSTORE_PATH="${KEYSTORE_PATH:-$HOME/.keys/antigravity-zr.keystore}"
KEY_ALIAS="${KEY_ALIAS:-antigravity-zr}"
KEY_PASS="${KEY_PASS:-}"
if [ -z "$KEY_PASS" ]; then
    KEY_PASS_FILE="$(dirname "$KEYSTORE_PATH")/antigravity-zr.pass"
    if [ -f "$KEY_PASS_FILE" ]; then
        KEY_PASS="$(tr -d '\r\n' < "$KEY_PASS_FILE")"
    fi
fi

while [ "$#" -gt 0 ]; do
    case "$1" in
        --version)
            if [ "$#" -lt 2 ] || [ -z "${2:-}" ]; then
                echo "Missing value for --version" >&2
                exit 2
            fi
            TARGET_VERSION="$2"
            shift 2
            ;;
        --skip-env)
            SKIP_ENV=1
            shift
            ;;
        *)
            echo "Unknown flag: $1" >&2
            exit 2
            ;;
    esac
done

# Compute deterministic monotonic versionCode from semver + optional -zrN suffix
# (e.g. 2.41.1 -> 2410100, 2.42.0 -> 2420000, 2.42.0-zr2 -> 2420002).
if ! [[ "$TARGET_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-zr[0-9]{1,2})?$ ]]; then
    echo "Invalid --version format: $TARGET_VERSION (expected X.Y.Z or X.Y.Z-zrN)" >&2
    exit 2
fi
VERSION_NAME="$TARGET_VERSION"
CORE_BASE_VERSION="${TARGET_VERSION%%-*}"
CORE_VERSION="$CORE_BASE_VERSION"
VERSION_CODE="$(python3 - "$TARGET_VERSION" <<'PY'
import re, sys
raw = sys.argv[1].lstrip("v")
base = raw.split("-")[0]
rev = 0
if "-" in raw:
    m = re.search(r"(\d+)", raw.split("-", 1)[1])
    if m:
        rev = min(int(m.group(1)), 99)
parts = [int(x) for x in (base.split(".") + ["0", "0", "0"])[:3]]
print(parts[0]*1000000 + parts[1]*10000 + parts[2]*100 + rev)
PY
)"

need() { command -v "$1" >/dev/null 2>&1 || { echo "Missing required tool: $1" >&2; exit 1; }; }
for t in aapt javac java d8 zipalign apksigner zip unzip python3 sha256sum keytool; do
    need "$t"
done

ANDROID_JAR="$SCRIPT_DIR/tools/android.jar"
[ -f "$ANDROID_JAR" ] || { echo "Missing $ANDROID_JAR" >&2; exit 1; }

EXTRACTED_DIR="$SCRIPT_DIR/vendor/extracted/v${CORE_BASE_VERSION}"
RAW_CORE="$EXTRACTED_DIR/Antigravity-arm64/resources/bin/language_server"
WEB_OFFICIAL="$EXTRACTED_DIR/web_official"
[ -f "$RAW_CORE" ] || { echo "Missing official core for v${TARGET_VERSION}: $RAW_CORE" >&2; exit 1; }
[ -d "$WEB_OFFICIAL" ] || { echo "Missing official web bundle for v${TARGET_VERSION}: $WEB_OFFICIAL" >&2; exit 1; }

# Stage build inside executable tmp dir when running on Android noexec /sdcard.
BASE_TMP="${TMPDIR:-}"
if [ -z "$BASE_TMP" ]; then
    if [ -n "${PREFIX:-}" ] && [ -d "$PREFIX/tmp" ]; then
        BASE_TMP="$PREFIX/tmp"
    else
        BASE_TMP="/tmp"
    fi
fi
WORK_DIR="$(mktemp -d "${BASE_TMP}/zr-build.XXXXXX")"
trap 'rm -rf "$WORK_DIR"' EXIT
mkdir -p "$WORK_DIR"/{gen,obj,dex,assets/runtime/bin,assets/runtime/lib,assets/runtime/certs,assets/web,assets/env,res}
mkdir -p "$SCRIPT_DIR/dist"

echo "[1/9] Generating BuildConfig.java and resources (v${VERSION_NAME}, code=${VERSION_CODE})"
mkdir -p "$WORK_DIR/gen/com/agy/zr"
cat > "$WORK_DIR/gen/com/agy/zr/BuildConfig.java" <<EOF
package com.agy.zr;

public final class BuildConfig {
    public static final String PACKAGE_NAME = "${PKG}";
    public static final String APP_NAME = "${APP_NAME}";
    public static final String APP_FULL_NAME = "${APP_FULL_NAME}";
    public static final String VERSION_NAME = "${VERSION_NAME}";
    public static final int VERSION_CODE = ${VERSION_CODE};
    public static final String CORE_VERSION = "${CORE_VERSION}";
    public static final int ENGINE_PORT = ${PORT};
    public static final String GITHUB_REPO = "${GITHUB_REPO}";
    public static final String PLUGINS_CATALOG_URL = "${PLUGINS_CATALOG_URL}";
}
EOF

cp -r "$SCRIPT_DIR/app/src/main/res/"* "$WORK_DIR/res/"
mkdir -p "$WORK_DIR/res/values"
cat > "$WORK_DIR/res/values/gen.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">${APP_NAME}</string>
</resources>
EOF

# Write literal versionCode/versionName in staged AndroidManifest.xml for full ROM PackageParser compatibility.
sed -e "s|@integer/app_version_code|${VERSION_CODE}|g" \
    -e "s|@string/app_version_name|${VERSION_NAME}|g" \
    "$SCRIPT_DIR/app/src/main/AndroidManifest.xml" > "$WORK_DIR/AndroidManifest.xml"

echo "[2/9] Staging and AOT-patching language_server v${TARGET_VERSION} (fail-closed)"
STAGED_CORE="$WORK_DIR/assets/runtime/bin/liblanguage_server.so"
cp -f "$RAW_CORE" "$STAGED_CORE"
chmod 755 "$STAGED_CORE"
python3 "$SCRIPT_DIR/patches/patch_runner.py" "$STAGED_CORE"
python3 "$SCRIPT_DIR/patches/patch_runner.py" "$STAGED_CORE" --verify

echo "[3/9] Staging Termux Android-compatible glibc and CA certs"
cp -f "$SCRIPT_DIR/core/glibc/"* "$WORK_DIR/assets/runtime/lib/"
cp -f "$SCRIPT_DIR/core/glibc/ld-linux-aarch64.so.1" "$WORK_DIR/assets/runtime/bin/libloader.so"
cp -f "$SCRIPT_DIR/core/certs/ca-certificates.crt" "$WORK_DIR/assets/runtime/certs/ca-certificates.crt"
chmod 755 "$WORK_DIR/assets/runtime/bin/"* "$WORK_DIR/assets/runtime/lib/"*

echo "[4/9] Verifying dynamic linker dependencies (ld-linux --list)"
if [ "${SKIP_LDCHECK:-0}" -eq 0 ]; then
    LD_OUT="$(env -u LD_LIBRARY_PATH -u LD_PRELOAD \
        "$WORK_DIR/assets/runtime/bin/libloader.so" \
        --library-path "$WORK_DIR/assets/runtime/lib" \
        --list "$STAGED_CORE")"
    echo "$LD_OUT"
    if echo "$LD_OUT" | grep -q "not found"; then
        echo "FAIL: missing shared library dependency!" >&2
        exit 1
    fi
else
    echo "  SKIP_LDCHECK=1 (cross-architecture runner)"
fi

echo "[4b/9] Generating fail-closed SHA-256 runtime manifest.json"
python3 - "$WORK_DIR/assets/runtime" <<'PY'
import hashlib, json, os, sys
root = sys.argv[1]
files = {}
for dp, _, fns in os.walk(root):
    for fn in sorted(fns):
        if fn == "manifest.json":
            continue
        full = os.path.join(dp, fn)
        rel = os.path.relpath(full, root).replace("\\", "/")
        h = hashlib.sha256()
        with open(full, "rb") as f:
            for chunk in iter(lambda: f.read(65536), b""):
                h.update(chunk)
        files[rel] = h.hexdigest()
out = os.path.join(root, "manifest.json")
with open(out, "w", encoding="utf-8") as f:
    json.dump({"schema": 1, "files": files}, f, indent=2, sort_keys=True)
print(f"  manifest.json hashed {len(files)} runtime files")
PY

echo "[5/9] Staging official Web UI + ZR bridge and validating JS syntax"
cp -r "$WEB_OFFICIAL/"* "$WORK_DIR/assets/web/"
mkdir -p "$WORK_DIR/assets/web/zr"
cp -f "$SCRIPT_DIR/web/zr/"*.js "$WORK_DIR/assets/web/zr/"
if command -v node >/dev/null 2>&1; then
    for jsf in "$WORK_DIR/assets/web/zr/"*.js; do
        node --check "$jsf"
    done
fi

if [ "$SKIP_ENV" -eq 0 ]; then
    if [ ! -f "$SCRIPT_DIR/vendor/termux/bootstrap-aarch64.zip" ]; then
        echo "FAIL: Missing $SCRIPT_DIR/vendor/termux/bootstrap-aarch64.zip (pass --skip-env only for dev builds without Bionic bootstrap)" >&2
        exit 1
    fi
    echo "[5b/9] Preparing 10-char rewritten Bionic bootstrap (com.agy.zr)"
    BOOTSTRAP_CACHE="$SCRIPT_DIR/vendor/termux/bootstrap-com.agy.zr.tar.gz"
    if [ ! -f "$BOOTSTRAP_CACHE" ] || [ "$SCRIPT_DIR/env/prepare_bootstrap.py" -nt "$BOOTSTRAP_CACHE" ]; then
        python3 "$SCRIPT_DIR/env/prepare_bootstrap.py" \
            "$SCRIPT_DIR/vendor/termux/bootstrap-aarch64.zip" \
            "$BOOTSTRAP_CACHE"
    fi
    cp -f "$BOOTSTRAP_CACHE" "$WORK_DIR/assets/env/bootstrap.tar.gz"
fi
if [ ! -f "$SCRIPT_DIR/env/99-zr-deb-rewrite.conf" ]; then
    echo "Missing env/99-zr-deb-rewrite.conf" >&2
    exit 1
fi
DEB_SRC_SHA="$(sha256sum "$SCRIPT_DIR/env/zr_deb_rewrite.c" | awk '{print $1}')"
DEB_RECORDED_SHA="$(cat "$SCRIPT_DIR/env/bin/zr-deb-rewrite.src.sha256" 2>/dev/null | tr -d '\r\n' || true)"
if [ ! -f "$SCRIPT_DIR/env/bin/zr-deb-rewrite" ] || [ "$DEB_SRC_SHA" != "$DEB_RECORDED_SHA" ]; then
    if [ "$(uname -m)" = "aarch64" ] && command -v clang >/dev/null 2>&1; then
        echo "  Rebuilding native ARM64 env/bin/zr-deb-rewrite from env/zr_deb_rewrite.c"
        mkdir -p "$SCRIPT_DIR/env/bin"
        clang -O2 -march=armv8-a -fstack-protector-strong -D_FORTIFY_SOURCE=2 -Wall -Wextra -Werror \
            -o "$WORK_DIR/zr-deb-rewrite" "$SCRIPT_DIR/env/zr_deb_rewrite.c"
        strip "$WORK_DIR/zr-deb-rewrite" 2>/dev/null || true
        cp -f "$WORK_DIR/zr-deb-rewrite" "$SCRIPT_DIR/env/bin/zr-deb-rewrite"
        printf '%s\n' "$DEB_SRC_SHA" > "$SCRIPT_DIR/env/bin/zr-deb-rewrite.src.sha256"
    else
        echo "FAIL: env/bin/zr-deb-rewrite is missing or out of sync with env/zr_deb_rewrite.c (rebuild on aarch64 first)" >&2
        exit 1
    fi
fi
cp -f "$SCRIPT_DIR/env/bin/zr-deb-rewrite" "$WORK_DIR/assets/env/zr-deb-rewrite"
cp -f "$SCRIPT_DIR/env/99-zr-deb-rewrite.conf" "$WORK_DIR/assets/env/99-zr-deb-rewrite.conf"
chmod 755 "$WORK_DIR/assets/env/zr-deb-rewrite"

echo "[6/9] Generating R.java via aapt"
aapt package -f -m \
    -J "$WORK_DIR/gen" \
    -M "$WORK_DIR/AndroidManifest.xml" \
    -S "$WORK_DIR/res" \
    -I "$ANDROID_JAR"

echo "[7/9] Compiling Java sources and dexing with d8"
JAVA_SRCS=()
while IFS= read -r -d '' f; do
    JAVA_SRCS+=("$f")
done < <(find "$SCRIPT_DIR/app/src/main/java" "$WORK_DIR/gen" -name '*.java' -print0)

javac -encoding UTF-8 -source 8 -target 8 \
    -cp "$ANDROID_JAR" \
    -d "$WORK_DIR/obj" \
    "${JAVA_SRCS[@]}"

CLASS_FILES=()
while IFS= read -r -d '' f; do
    CLASS_FILES+=("$f")
done < <(find "$WORK_DIR/obj" -name '*.class' -print0)

d8 --min-api "$MIN_API" --lib "$ANDROID_JAR" --output "$WORK_DIR/dex" "${CLASS_FILES[@]}"
[ -f "$WORK_DIR/dex/classes.dex" ] || { echo "d8 failed to emit classes.dex" >&2; exit 1; }

echo "[8/9] Packaging unaligned APK + injecting classes.dex & intact bootstrap.tar.gz"
aapt package -f \
    -M "$WORK_DIR/AndroidManifest.xml" \
    -S "$WORK_DIR/res" \
    -I "$ANDROID_JAR" \
    -A "$WORK_DIR/assets" \
    -F "$WORK_DIR/unaligned.apk"

( cd "$WORK_DIR/dex" && zip -q -u "$WORK_DIR/unaligned.apk" classes.dex )

if [ -f "$WORK_DIR/assets/env/bootstrap.tar.gz" ]; then
    python3 - "$WORK_DIR/unaligned.apk" "$WORK_DIR/assets/env/bootstrap.tar.gz" <<'PY'
import os, shutil, sys, zipfile
apk_path, gz_path = sys.argv[1], sys.argv[2]
tmp_apk = apk_path + ".tmp"
with zipfile.ZipFile(apk_path, "r") as zin, zipfile.ZipFile(tmp_apk, "w") as zout:
    for item in zin.infolist():
        if item.filename in ("assets/env/bootstrap.tar", "assets/env/bootstrap.tar.gz"):
            continue
        zout.writestr(item, zin.read(item.filename))
    zout.write(gz_path, "assets/env/bootstrap.tar.gz", compress_type=zipfile.ZIP_STORED)
shutil.move(tmp_apk, apk_path)
PY
fi

echo "[9/9] Zipaligning, signing (v2+v3), and verifying final APK"
if [ -z "$KEY_PASS" ]; then
    echo "FAIL: KEY_PASS is not set (export KEY_PASS or store it in $(dirname "$KEYSTORE_PATH")/antigravity-zr.pass with chmod 600)" >&2
    exit 1
fi
if [ ! -f "$KEYSTORE_PATH" ]; then
    if [ "${ALLOW_GEN_KEYSTORE:-0}" -ne 1 ]; then
        echo "FAIL: Release keystore not found at $KEYSTORE_PATH (set ALLOW_GEN_KEYSTORE=1 only when creating a brand-new signing key)" >&2
        exit 1
    fi
    mkdir -p "$(dirname "$KEYSTORE_PATH")"
    echo "  Creating permanent release keystore at $KEYSTORE_PATH"
    umask 077
    KEY_PASS="$KEY_PASS" keytool -genkeypair \
        -keystore "$KEYSTORE_PATH" \
        -storetype PKCS12 \
        -alias "$KEY_ALIAS" \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000 \
        -storepass:env KEY_PASS \
        -keypass:env KEY_PASS \
        -dname "CN=Antigravity ZR, OU=Unofficial Android, O=zamallrock" >/dev/null 2>&1
fi

OUT_APK="$SCRIPT_DIR/dist/Antigravity-ZR-Android-v${VERSION_NAME}.apk"
zipalign -f -p 4 "$WORK_DIR/unaligned.apk" "$WORK_DIR/aligned.apk"
KEY_PASS="$KEY_PASS" apksigner sign \
    --v1-signing-enabled false \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --v4-signing-enabled false \
    --ks "$KEYSTORE_PATH" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass env:KEY_PASS \
    --key-pass env:KEY_PASS \
    --out "$OUT_APK" \
    "$WORK_DIR/aligned.apk"

apksigner verify --verbose "$OUT_APK"
SHA_VAL="$(sha256sum "$OUT_APK" | awk '{print $1}')"
printf '%s  %s\n' "$SHA_VAL" "$(basename "$OUT_APK")" > "$SCRIPT_DIR/dist/SHA256SUMS.txt"
rm -rf "$WORK_DIR"
ls -lh "$OUT_APK"
echo "BUILD SUCCESS: $OUT_APK"
