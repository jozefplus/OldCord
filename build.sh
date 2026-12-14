#!/data/data/com.termux/files/usr/bin/bash
# Build, sign and (optionally) install OldCord: ./build.sh [install]
set -e
cd "$(dirname "$0")"

if [ ! -f "deps/native/out/lib/libdave.a" ] || [ ! -f "deps/conscrypt/classes.jar" ]; then
  echo "Dependencies missing; running scripts/build-deps.sh..."
  bash scripts/build-deps.sh
fi

SDK="${ANDROID_HOME:-$HOME/android-sdk}"
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/android-ndk-r24}"
AJ="$SDK/platforms/android-19/android.jar"
CONS="deps/conscrypt"
NAT="deps/native/out"
HOST_TAG="linux-aarch64"
[ -d "$NDK/toolchains/llvm/prebuilt/$HOST_TAG" ] || HOST_TAG="linux-x86_64"
CXX="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin/armv7a-linux-androideabi19-clang++"

OUT=build
rm -rf $OUT && mkdir -p $OUT/gen $OUT/classes $OUT/dex $OUT/lib/armeabi-v7a

aapt package -f -m -J $OUT/gen -M AndroidManifest.xml -S res -A assets -I "$AJ"
javac --release 8 -encoding UTF-8 -Xlint:-options -cp "$AJ:$CONS/classes.jar" -d $OUT/classes \
  $(find src $OUT/gen -name '*.java')
d8 --min-api 19 --lib "$AJ" --output $OUT/dex $(find $OUT/classes -name '*.class') "$CONS/classes.jar" 2>&1 | grep -v '^Warning' || true

cp "$CONS/jni/armeabi-v7a/libconscrypt_jni.so" $OUT/lib/armeabi-v7a/
"$CXX" -std=c++17 -O2 -shared -fPIC -static-libstdc++ -I"$NAT/include" jni/voice_jni.cpp \
  "$NAT/lib/libdave.a" "$NAT/lib/libmlspp.a" "$NAT/lib/libhpke.a" \
  "$NAT/lib/libtls_syntax.a" "$NAT/lib/libbytes.a" \
  "$NAT/lib/libssl.a" "$NAT/lib/libcrypto.a" \
  "$NAT/lib/libopus.a" "$NAT/lib/libsodium.a" -lm -llog \
  -o $OUT/lib/armeabi-v7a/libvoice_jni.so

aapt package -f -M AndroidManifest.xml -S res -A assets -I "$AJ" -F $OUT/unsigned.apk
( cd $OUT/dex && aapt add -f ../unsigned.apk classes.dex >/dev/null )
( cd $OUT && aapt add -f unsigned.apk lib/armeabi-v7a/libconscrypt_jni.so lib/armeabi-v7a/libvoice_jni.so >/dev/null )

[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias key -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=OldCord" >/dev/null 2>&1
zipalign -f 4 $OUT/unsigned.apk $OUT/aligned.apk
apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version 19 --out $OUT/OldCord.apk $OUT/aligned.apk
ls -lh $OUT/OldCord.apk

if [ "$1" = install ]; then
  DEV="${DEV:-10.19.89.150:5555}"
  adb connect "$DEV" >/dev/null
  adb -s "$DEV" install -r $OUT/OldCord.apk
fi
