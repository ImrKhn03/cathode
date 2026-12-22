#!/usr/bin/env bash
# Builds the signed TV and remote APKs and their SHA-256 files for a GitHub release. The key lives outside
# the repository, by default at ~/.android/cathode-release.jks, with its password in the macOS Keychain.
set -euo pipefail

cd "$(dirname "$0")/.."
export CATHODE_KEYSTORE="${CATHODE_KEYSTORE:-$HOME/.android/cathode-release.jks}"
if [ -z "${CATHODE_KEYSTORE_PASSWORD:-}" ]; then
    CATHODE_KEYSTORE_PASSWORD="$(security find-generic-password -a cathode-release -s 'Cathode release key' -w)"
fi
export CATHODE_KEYSTORE_PASSWORD

./gradlew test :app:assembleRelease :remote-app:assembleRelease --console=plain -q

VERSION=$(sed -nE 's/^app-version = "([^"]+)".*/\1/p' gradle/libs.versions.toml)
OUT=build/release
rm -rf "$OUT"
mkdir -p "$OUT"
cp app/build/outputs/apk/release/app-release.apk "$OUT/cathode-tv-$VERSION.apk"
cp remote-app/build/outputs/apk/release/remote-app-release.apk "$OUT/cathode-remote-$VERSION.apk"

APKSIGNER=$(ls -d "${ANDROID_HOME:-$(sed -nE 's/^sdk.dir=//p' local.properties)}"/build-tools/*/apksigner | sort -V | tail -1)
for apk in "cathode-tv-$VERSION.apk" "cathode-remote-$VERSION.apk"; do
    (cd "$OUT" && shasum -a 256 "$apk" > "$apk.sha256")
    echo "Built $OUT/$apk"
    "$APKSIGNER" verify --print-certs "$OUT/$apk" | grep -E "certificate (DN|SHA-256 digest)"
    cat "$OUT/$apk.sha256"
done
