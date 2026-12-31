#!/usr/bin/env bash
# Build sem Gradle: aapt2 + javac + d8 + apksigner. Uso: ./build.sh [install]
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
BT="$SDK/build-tools/36.1.0"
JAR="$SDK/platforms/android-36/android.jar"
: "${JAVA_HOME:=/c/Program Files/Android/Android Studio/jbr}"
export PATH="$JAVA_HOME/bin:$PATH"

rm -rf out && mkdir -p out/classes out/dex
"$BT/aapt2" compile --dir res -o out/res.zip
"$BT/aapt2" link -o out/base.apk --manifest AndroidManifest.xml -I "$JAR" -R out/res.zip -A assets --auto-add-overlay \
  --min-sdk-version 33 --target-sdk-version 34
# LiteRT (TensorFlow Lite) em libs/: jars no classpath e no dex, .so em lib/arm64-v8a do APK
CP="$(cygpath -w "$JAR")"
for j in libs/*.jar; do CP="$CP;$(cygpath -w "$j")"; done
javac --release 17 -encoding UTF-8 -nowarn -Xlint:-options -cp "$CP" -d out/classes $(find src -name '*.java')
# classes num jar: a lista de .class estoura o limite de linha de comando do Windows
(cd out/classes && jar cf ../classes.jar .)
"$BT/d8.bat" --release --min-api 33 --lib "$JAR" --output out/dex out/classes.jar libs/*.jar
cp out/base.apk out/unsigned.apk
(cd out/dex && jar uf ../unsigned.apk classes*.dex)
mkdir -p out/native/lib/arm64-v8a && cp libs/arm64-v8a/*.so out/native/lib/arm64-v8a/
(cd out/native && jar uf ../unsigned.apk lib)
"$BT/zipalign" -f -p 4 out/unsigned.apk out/aligned.apk
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias lince -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Lince" >/dev/null
"$BT/apksigner.bat" sign --ks debug.keystore --ks-pass pass:android --out LinceCam.apk out/aligned.apk
echo "OK -> $(pwd)/LinceCam.apk"
if [ "${1:-}" = install ]; then "$SDK/platform-tools/adb.exe" ${ADB_SERIAL:+-s $ADB_SERIAL} install -r LinceCam.apk; fi
