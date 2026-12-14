#!/usr/bin/env bash
#
# Build signed release APKs for MTProto Finder.
#
# Produces three installable APKs in ./dist:
#   mtproto-finder-<version>-arm64-v8a.apk    (64-bit ARM phones)
#   mtproto-finder-<version>-armeabi-v7a.apk  (32-bit ARM phones)
#   mtproto-finder-<version>-universal.apk    (every ABI, larger)
#
# Usage:
#   ./build-release.sh                 # all three variants
#   ./build-release.sh arm64-v8a       # only the ones named on the command line
#
# Optional environment variables:
#   KEYSTORE_PASS      signing password (default: mtprotofinder)
#   KEYSTORE_ALIAS     key alias       (default: mtprotofinder)
#   USE_MIRROR=1       add gradle-mirror.init.gradle (for blocked dl.google.com)
#   GRADLE_EXTRA_ARGS  extra args forwarded to gradle, e.g. "-Dhttp.proxyHost="
#
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

GRADLEW="$SCRIPT_DIR/gradlew"
if [[ ! -x "$GRADLEW" ]]; then
    echo "error: $GRADLEW not found or not executable" >&2
    exit 1
fi

if [[ ! -f local.properties && -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" ]]; then
    echo "error: no Android SDK. Set ANDROID_HOME or create local.properties with sdk.dir=..." >&2
    exit 1
fi

ALL_VARIANTS=(arm64-v8a armeabi-v7a universal)
if [[ $# -gt 0 ]]; then
    VARIANTS=("$@")
else
    VARIANTS=("${ALL_VARIANTS[@]}")
fi
for v in "${VARIANTS[@]}"; do
    case "$v" in
        arm64-v8a|armeabi-v7a|universal) ;;
        *) echo "error: unknown variant '$v' (use: ${ALL_VARIANTS[*]})" >&2; exit 1 ;;
    esac
done

# --- Go AAR (built from finderlib/ sources; never committed) -----------
if [[ ! -f app/libs/finderlib.aar || finderlib/finder.go -nt app/libs/finderlib.aar ]]; then
    echo "==> building app/libs/finderlib.aar from finderlib/ (gomobile)"
    mkdir -p app/libs
    (cd finderlib && go tool gomobile bind -target=android -androidapi 21 -o ../app/libs/finderlib.aar .)
fi

# --- Signing key -----------------------------------------------------------
KEYSTORE_DIR="$SCRIPT_DIR/keystore"
KEYSTORE_FILE="$KEYSTORE_DIR/release.jks"
KEYSTORE_PROPS="$SCRIPT_DIR/keystore.properties"
KEYSTORE_PASS="${KEYSTORE_PASS:-mtprotofinder}"
KEYSTORE_ALIAS="${KEYSTORE_ALIAS:-mtprotofinder}"

if [[ ! -f "$KEYSTORE_FILE" ]]; then
    echo "==> creating release keystore at keystore/release.jks"
    mkdir -p "$KEYSTORE_DIR"
    keytool -genkeypair -v \
        -keystore "$KEYSTORE_FILE" \
        -storetype JKS \
        -alias "$KEYSTORE_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KEYSTORE_PASS" -keypass "$KEYSTORE_PASS" \
        -dname "CN=MTProto Finder, OU=Android, O=MTProtoFinder, C=IR"
fi

cat > "$KEYSTORE_PROPS" <<EOF
storeFile=keystore/release.jks
storePassword=$KEYSTORE_PASS
keyAlias=$KEYSTORE_ALIAS
keyPassword=$KEYSTORE_PASS
EOF

# --- Gradle flags ----------------------------------------------------------
GRADLE_ARGS=(--console=plain)
if [[ "${USE_MIRROR:-0}" == "1" && -f gradle-mirror.init.gradle ]]; then
    GRADLE_ARGS+=(-I gradle-mirror.init.gradle)
fi
# shellcheck disable=SC2206
if [[ -n "${GRADLE_EXTRA_ARGS:-}" ]]; then
    GRADLE_ARGS+=($GRADLE_EXTRA_ARGS)
fi

VERSION_NAME="$(sed -n 's/.*versionName *= *"\([^"]*\)".*/\1/p' app/build.gradle.kts | head -1)"
VERSION_NAME="${VERSION_NAME:-1.0}"

mkdir -p dist
APK_SRC="app/build/outputs/apk/release/app-release.apk"
BUILT=()

for variant in "${VARIANTS[@]}"; do
    echo
    echo "==> assembling release APK for $variant"
    ./gradlew "${GRADLE_ARGS[@]}" -Pabi="$variant" assembleRelease

    if [[ ! -f "$APK_SRC" ]]; then
        echo "error: expected $APK_SRC after build" >&2
        exit 1
    fi

    out="dist/mtproto-finder-${VERSION_NAME}-${variant}.apk"
    cp -f "$APK_SRC" "$out"
    BUILT+=("$out")
    echo "    -> $out ($(du -h "$out" | cut -f1)), ABIs: $(unzip -l "$out" | grep -o 'lib/[^/]*/' | sort -u | tr -d ' /' | tr '\n' ' ')"
done

echo
echo "==> done. APKs in $SCRIPT_DIR/dist:"
for apk in "${BUILT[@]}"; do
    printf '    %-45s %s\n' "$(basename "$apk")" "$(du -h "$apk" | cut -f1)"
done
echo
echo "Install with: adb install -r <apk>"
