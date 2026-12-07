# Wakelu toolchain env for the plain-kotlinc test scripts (tools/*_test.sh, tools/check.sh, the Link suite).
# Point these at your own installs; the defaults follow the usual Android SDK layout.
#   JAVA_HOME        a JDK 17
#   ANDROID_HOME     an Android SDK with platforms/android-36 and build-tools/36.1.0 (ANDROID_SDK_ROOT also works)
#   KOTLINC          kotlinc 1.9.x (default: kotlinc on PATH)
#   KOTLIN_STDLIB    kotlin-stdlib.jar matching that kotlinc (default: <kotlinc home>/lib/kotlin-stdlib.jar)
#   KOTLIN_ANNOT     org.jetbrains annotations.jar (default: <kotlinc home>/lib/annotations-13.0.jar)
if [ -n "${JAVA_HOME:-}" ]; then export PATH="$JAVA_HOME/bin:$PATH"; else JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")"; export JAVA_HOME; fi
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
PLATFORM="android-36"
BT_VER="36.1.0"
BT="$SDK/build-tools/$BT_VER"
ANDROID_JAR="$SDK/platforms/$PLATFORM/android.jar"
KOTLINC="${KOTLINC:-$(command -v kotlinc || echo kotlinc)}"
_KHOME="$(dirname "$(dirname "$(readlink -f "$KOTLINC" 2>/dev/null || echo "$KOTLINC")")")"
KSTDLIB="${KOTLIN_STDLIB:-$_KHOME/lib/kotlin-stdlib.jar}"
ANNOT="${KOTLIN_ANNOT:-$(ls "$_KHOME"/lib/annotations-*.jar 2>/dev/null | head -1)}"
KJ="-J-Xmx${KOTLIN_HEAP:-900m}"
PKG="com.lulabs.wakelu"
PKG_PATH="com/lulabs/wakelu"
MIN_SDK=31
