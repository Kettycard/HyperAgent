#!/usr/bin/env bash
# Build HyperAgent APK via Gradle using the bundled JDK 17 and Android 36 SDK in .toolchain/.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TC="$ROOT/.toolchain"
SDK="$TC/sdk"
KEYSTORE="$TC/dev.keystore"

W() {
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -w "$1"
  elif command -v wslpath >/dev/null 2>&1; then
    wslpath -w "$1"
  else
    echo "$1"
  fi
}

if [ -d "$TC/jdk/bin" ]; then
  export JAVA_HOME="$TC/jdk"
  export PATH="$TC/jdk/bin:$PATH"
fi

export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"

VERSION_CODE="${VERSION_CODE:-66}"
VERSION_NAME="${VERSION_NAME:-6.8}"

# Ensure build-tools/36.0.0 directory exists (AGP matches directory name to Pkg.Revision)
if [ ! -d "$SDK/build-tools/36.0.0" ] && [ -d "$SDK/build-tools/android-16" ]; then
  echo "== Preparing build-tools/36.0.0"
  cp -r "$SDK/build-tools/android-16" "$SDK/build-tools/36.0.0"
fi

# Ensure Android SDK license file exists for non-interactive Gradle builds
if [ ! -f "$SDK/licenses/android-sdk-license" ]; then
  mkdir -p "$SDK/licenses"
  printf '\n24333f8a63b6825ea9c5514f83c2829b004d1fee\nd56f5187479451eabf01fb78af6dfcb131a6481e\n' > "$SDK/licenses/android-sdk-license"
fi

# Ensure dev.keystore exists
if [ ! -f "$KEYSTORE" ]; then
  echo "== Generating dev.keystore"
  keytool -genkeypair -v -keystore "$(W "$KEYSTORE")" -storepass android -keypass android \
    -alias rearscreen -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=RearScreen, OU=Dev, O=Local, L=Beijing, ST=Beijing, C=CN" >/dev/null 2>&1
fi

# Ensure Gradle 8.14.3 is available under .toolchain/gradle
GRADLE_VER="8.14.3"
GRADLE_DIR="$TC/gradle/gradle-$GRADLE_VER"
GRADLE_BIN="$GRADLE_DIR/bin/gradle"
if [ ! -f "$GRADLE_BIN" ]; then
  mkdir -p "$TC/gradle"
  ZIP="$TC/dl/gradle-$GRADLE_VER-bin.zip"
  if [ ! -f "$ZIP" ]; then
    echo "== Downloading Gradle $GRADLE_VER"
    mkdir -p "$TC/dl"
    if ! curl -fL --connect-timeout 15 -o "$ZIP" "https://mirrors.cloud.tencent.com/gradle/gradle-$GRADLE_VER-bin.zip"; then
      curl -fL --connect-timeout 15 -o "$ZIP" "https://services.gradle.org/distributions/gradle-$GRADLE_VER-bin.zip"
    fi
  fi
  echo "== Extracting Gradle $GRADLE_VER"
  unzip -q -o "$ZIP" -d "$TC/gradle"
fi

echo "== Gradle assembleRelease (v$VERSION_NAME / $VERSION_CODE)"
if [ -f "$TC/jdk/bin/java.exe" ] && [ -f "$GRADLE_DIR/bin/gradle.bat" ]; then
  export JAVA_HOME="$(W "$TC/jdk")"
  export ANDROID_HOME="$(W "$SDK")"
  export ANDROID_SDK_ROOT="$(W "$SDK")"
  export WSLENV="${WSLENV:+$WSLENV:}JAVA_HOME:ANDROID_HOME:ANDROID_SDK_ROOT"
  cmd.exe /c "$(W "$GRADLE_DIR/bin/gradle.bat")" -p "$(W "$ROOT")" :app:assembleRelease \
    -PVERSION_CODE="$VERSION_CODE" \
    -PVERSION_NAME="$VERSION_NAME" \
    --no-daemon
else
  "$GRADLE_BIN" -p "$(W "$ROOT")" :app:assembleRelease \
    -PVERSION_CODE="$VERSION_CODE" \
    -PVERSION_NAME="$VERSION_NAME" \
    --no-daemon
fi

mkdir -p "$ROOT/build"
cp "$ROOT/app/build/outputs/apk/release/app-release.apk" "$ROOT/build/rear-screen-status.apk"
echo "Signed APK: $ROOT/build/rear-screen-status.apk"
