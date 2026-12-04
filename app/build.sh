#!/bin/sh
# Build a debug-signed APK with the stock Android SDK and JDK.
set -eu
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
bt="$ANDROID_HOME/build-tools/35.0.0"
platform="$ANDROID_HOME/platforms/android-35/android.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir -p "$out/classes" build
find src/main/java ../tools/rcsp-ref/src -name '*.java' ! -name SelfTest.java > "$out/sources"
javac -source 8 -target 8 -bootclasspath "$platform:$bt/core-lambda-stubs.jar" -d "$out/classes" @"$out/sources"
jar cf "$out/classes.jar" -C "$out/classes" .
"$bt/d8" --lib "$platform" --min-api 31 --output "$out" "$out/classes.jar"
set --
if [ -n "${BUDS3_ART:-}" ]; then
    mkdir "$out/assets"
    cp "$BUDS3_ART" "$out/assets/buds3.png"
    set -- -A "$out/assets"
fi
"$bt/aapt2" link -I "$platform" --manifest src/main/AndroidManifest.xml --version-code 1 --version-name 0.1 "$@" -o "$out/app.apk"
(cd "$out" && zip -q app.apk classes.dex)
"$bt/zipalign" -f 4 "$out/app.apk" "$out/aligned.apk"
key=build/debug.keystore
if [ ! -f "$key" ]; then keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias debug -keyalg RSA -validity 3650 -dname CN=xearbudsd; fi
"$bt/apksigner" sign --ks "$key" --ks-pass pass:android --out build/xearbudsd-debug.apk "$out/aligned.apk"
"$bt/apksigner" verify build/xearbudsd-debug.apk
