#!/usr/bin/env bash
# Compila Clan Peques. Instala el SDK de Android si falta y deja el APK en dist/clan-peques.apk.
# Uso: ./build.sh [fast]   (fast = solo el APK; sin él, también tests y lint)
set -euo pipefail
cd "$(dirname "$0")"

export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
SDKM="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"

if [ ! -x "$SDKM" ]; then
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  curl -fsSL -o /tmp/clt.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  unzip -q -o /tmp/clt.zip -d "$ANDROID_HOME/cmdline-tools"
  rm -rf "$ANDROID_HOME/cmdline-tools/latest"
  mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
fi
if [ ! -d "$ANDROID_HOME/platforms/android-37.0" ] || [ ! -d "$ANDROID_HOME/build-tools/36.0.0" ]; then
  yes | "$SDKM" --licenses >/dev/null 2>&1 || true
  "$SDKM" "platforms;android-37.0" "platforms;android-36" "build-tools;36.0.0" "build-tools;37.0.0" "platform-tools" >/dev/null
fi
# Gradle pide la plataforma como android-37.
[ -e "$ANDROID_HOME/platforms/android-37" ] || ln -s "$ANDROID_HOME/platforms/android-37.0" "$ANDROID_HOME/platforms/android-37"
echo "sdk.dir=$ANDROID_HOME" > local.properties

if [ "${1:-}" = fast ]; then
  ./gradlew --no-daemon assembleRelease
else
  ./gradlew --no-daemon testDebugUnitTest lintDebug assembleRelease
fi

mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk dist/clan-peques.apk
echo "APK: $(pwd)/dist/clan-peques.apk"
