#!/usr/bin/env bash
# Build the CamHeic LSPosed module.
#
# Requirements:
#   * JDK 8+ (javac, keytool)
#   * Android SDK build-tools directory containing lib/d8.jar and apksigner
#   * aapt
#   * android.jar, platform API 29 or newer
#
# Usage:
#   ANDROID_JAR=/path/to/android.jar BUILD_TOOLS=/path/to/build-tools ./build.sh
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_JAR:?set ANDROID_JAR to android.jar (API 29+)}"
: "${BUILD_TOOLS:?set BUILD_TOOLS to the Android build-tools directory}"
AAPT=${AAPT:-aapt}

rm -rf build/classes build/dex build/unsigned.apk build/aligned.apk build/camheic.apk
mkdir -p build/classes build/dex

javac --release 8 -cp "$ANDROID_JAR" -d build/classes $(find src -name '*.java')
java -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 --min-api 29 \
    --output build/dex $(find build/classes/com/dsh/camheic -name '*.class')
"$AAPT" package -f -M AndroidManifest.xml -A assets -I "$ANDROID_JAR" -F build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
zipalign -f 4 build/unsigned.apk build/aligned.apk

if [ ! -f build/debug.keystore ]; then
  keytool -genkeypair -keystore build/debug.keystore -alias camheic \
    -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 1000 \
    -dname "CN=CamHeic" >/dev/null 2>&1
fi

"$BUILD_TOOLS/apksigner" sign --ks build/debug.keystore \
  --ks-pass pass:android --key-pass pass:android \
  --out build/camheic.apk build/aligned.apk
"$BUILD_TOOLS/apksigner" verify build/camheic.apk
echo "built: $(pwd)/build/camheic.apk"
