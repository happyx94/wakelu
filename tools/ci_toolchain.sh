#!/usr/bin/env bash
# Wakelu CI toolchain (GitHub-hosted ubuntu runners): Android SDK platform 36 + build-tools 36.1.0 and a standalone
# kotlinc 1.9.22 for the plain-kotlinc JVM test suites (tools/env.sh). The kotlinc zip is checked against the SHA-256
# JetBrains publishes with the v1.9.22 release. Exports ANDROID_HOME, KOTLINC, KOTLIN_STDLIB, KOTLIN_ANNOT through
# $GITHUB_ENV when it is set. Usage: bash tools/ci_toolchain.sh
set -euo pipefail
KOTLIN_VER=1.9.22
KOTLIN_SHA256=88b39213506532c816ff56348c07bbeefe0c8d18943bffbad11063cf97cac3e6
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$SDK" ] || { echo "ANDROID_HOME is not set"; exit 1; }
SDKM="$SDK/cmdline-tools/latest/bin/sdkmanager"
[ -x "$SDKM" ] || SDKM="$(command -v sdkmanager)"
yes | "$SDKM" --licenses > /dev/null || true
"$SDKM" --install "platforms;android-36" "build-tools;36.1.0" > /dev/null
test -f "$SDK/platforms/android-36/android.jar"
test -x "$SDK/build-tools/36.1.0/aapt2"
K="${RUNNER_TEMP:-/tmp}/kotlinc-$KOTLIN_VER"
if [ ! -x "$K/kotlinc/bin/kotlinc" ]; then
  mkdir -p "$K"
  curl -fsSL -o "$K/k.zip" "https://github.com/JetBrains/kotlin/releases/download/v$KOTLIN_VER/kotlin-compiler-$KOTLIN_VER.zip"
  echo "$KOTLIN_SHA256  $K/k.zip" | sha256sum -c -
  unzip -q "$K/k.zip" -d "$K" && rm -f "$K/k.zip"
fi
"$K/kotlinc/bin/kotlinc" -version 2>&1 | head -1
ANNOT="$(ls "$K"/kotlinc/lib/annotations-*.jar | head -1)"
if [ -n "${GITHUB_ENV:-}" ]; then
  { echo "ANDROID_HOME=$SDK"; echo "KOTLINC=$K/kotlinc/bin/kotlinc"; echo "KOTLIN_STDLIB=$K/kotlinc/lib/kotlin-stdlib.jar"
    echo "KOTLIN_ANNOT=$ANNOT"; } >> "$GITHUB_ENV"
fi
