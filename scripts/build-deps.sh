#!/data/data/com.termux/files/usr/bin/bash
# Downloads and cross-compiles all native & Java dependencies for OldCord (armeabi-v7a, API 19).
set -e
cd "$(dirname "$0")/.."
NDK="${ANDROID_NDK_HOME:-$HOME/android-sdk/ndk/android-ndk-r24}"
HOST_TAG="linux-aarch64"
[ -d "$NDK/toolchains/llvm/prebuilt/linux-x86_64" ] && [ ! -L "$NDK/toolchains/llvm/prebuilt/linux-x86_64" ] && HOST_TAG="linux-x86_64"
TC="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
OUT="$PWD/deps/native/out"
NAT="$PWD/deps/native"

mkdir -p "$PWD/deps/conscrypt" "$OUT"
if [ ! -f "$PWD/deps/conscrypt/classes.jar" ]; then
  curl -fsSL -o "$PWD/deps/conscrypt.aar" \
    "https://repo1.maven.org/maven2/org/conscrypt/conscrypt-android/2.5.3/conscrypt-android-2.5.3.aar"
  unzip -o -q "$PWD/deps/conscrypt.aar" -d "$PWD/deps/conscrypt"
  rm -f "$PWD/deps/conscrypt.aar"
fi

if [ ! -f "$OUT/lib/libopus.a" ]; then
  curl -fsSL -o "$NAT/opus.tar.gz" "https://downloads.xiph.org/releases/opus/opus-1.5.2.tar.gz"
  tar xzf "$NAT/opus.tar.gz" -C "$NAT"
  (cd "$NAT/opus-1.5.2" && \
    CC="$TC/armv7a-linux-androideabi19-clang" AR="$TC/llvm-ar" RANLIB="$TC/llvm-ranlib" STRIP="$TC/llvm-strip" \
    ./configure --host=armv7a-linux-androideabi --prefix="$OUT" --disable-shared --enable-static --disable-doc --disable-extra-programs --disable-asm && \
    make -j4 && make install)
fi

if [ ! -f "$OUT/lib/libsodium.a" ]; then
  curl -fsSL -o "$NAT/sodium.tar.gz" "https://download.libsodium.org/libsodium/releases/libsodium-1.0.20.tar.gz"
  tar xzf "$NAT/sodium.tar.gz" -C "$NAT"
  (cd "$NAT/libsodium-1.0.20" && \
    CC="$TC/armv7a-linux-androideabi19-clang" AR="$TC/llvm-ar" RANLIB="$TC/llvm-ranlib" STRIP="$TC/llvm-strip" \
    ./configure --host=armv7a-linux-androideabi --prefix="$OUT" --disable-shared --enable-static --disable-soname-versions && \
    make -j4 && make install)
fi

if [ ! -f "$OUT/lib/libcrypto.a" ]; then
  curl -fsSL -o "$NAT/openssl.tar.gz" "https://github.com/openssl/openssl/releases/download/openssl-3.0.15/openssl-3.0.15.tar.gz"
  tar xzf "$NAT/openssl.tar.gz" -C "$NAT"
  (cd "$NAT/openssl-3.0.15" && \
    ANDROID_NDK_ROOT="$NDK" PATH="$TC:$PATH" \
    perl ./Configure android-arm -D__ANDROID_API__=19 no-shared no-tests no-ui-console --prefix="$OUT" && \
    make -j4 build_libs && make install_dev)
fi

if [ ! -d "$OUT/include/nlohmann" ]; then
  [ -d "$NAT/json" ] || git clone --depth 1 https://github.com/nlohmann/json.git "$NAT/json"
  cmake -S "$NAT/json" -B "$NAT/json-build" -G Ninja -DJSON_BuildTests=OFF -DCMAKE_INSTALL_PREFIX="$OUT"
  cmake --install "$NAT/json-build"
fi

if [ ! -f "$OUT/lib/libmlspp.a" ]; then
  [ -d "$NAT/mlspp" ] || git clone --depth 1 https://github.com/cisco/mlspp.git "$NAT/mlspp"
  cmake -S "$NAT/mlspp" -B "$NAT/mlspp-build" -G Ninja \
    -DCMAKE_SYSTEM_NAME=Android -DCMAKE_SYSTEM_VERSION=19 -DCMAKE_ANDROID_ARCH_ABI=armeabi-v7a \
    -DCMAKE_ANDROID_NDK="$NDK" -DCMAKE_ANDROID_STL_TYPE=c++_static \
    -DCMAKE_C_COMPILER="$TC/armv7a-linux-androideabi19-clang" \
    -DCMAKE_CXX_COMPILER="$TC/armv7a-linux-androideabi19-clang++" \
    -DCMAKE_AR="$TC/llvm-ar" -DCMAKE_RANLIB="$TC/llvm-ranlib" \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_PREFIX_PATH="$OUT" -DOPENSSL_ROOT_DIR="$OUT" -DOPENSSL_INCLUDE_DIR="$OUT/include" \
    -DOPENSSL_CRYPTO_LIBRARY="$OUT/lib/libcrypto.a" -DOPENSSL_SSL_LIBRARY="$OUT/lib/libssl.a" \
    -DMLS_CXX_NAMESPACE="mlspp" -DDISABLE_GREASE=ON -DTESTING=OFF -DCMAKE_INSTALL_PREFIX="$OUT"
  cmake --build "$NAT/mlspp-build" -j4 && cmake --install "$NAT/mlspp-build"
fi

if [ ! -f "$OUT/lib/libdave.a" ]; then
  [ -d "$NAT/libdave" ] || git clone --depth 1 https://github.com/discord/libdave.git "$NAT/libdave"
  cmake -S "$NAT/libdave/cpp" -B "$NAT/libdave-build" -G Ninja \
    -DCMAKE_SYSTEM_NAME=Android -DCMAKE_SYSTEM_VERSION=19 -DCMAKE_ANDROID_ARCH_ABI=armeabi-v7a \
    -DCMAKE_ANDROID_NDK="$NDK" -DCMAKE_ANDROID_STL_TYPE=c++_static \
    -DCMAKE_C_COMPILER="$TC/armv7a-linux-androideabi19-clang" \
    -DCMAKE_CXX_COMPILER="$TC/armv7a-linux-androideabi19-clang++" \
    -DCMAKE_AR="$TC/llvm-ar" -DCMAKE_RANLIB="$TC/llvm-ranlib" \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_PREFIX_PATH="$OUT" -DOPENSSL_ROOT_DIR="$OUT" -DOPENSSL_INCLUDE_DIR="$OUT/include" \
    -DOPENSSL_CRYPTO_LIBRARY="$OUT/lib/libcrypto.a" -DOPENSSL_SSL_LIBRARY="$OUT/lib/libssl.a" \
    -DBUILD_SHARED_LIBS=OFF -DTESTING=OFF -DCMAKE_INSTALL_PREFIX="$OUT"
  cmake --build "$NAT/libdave-build" -j4 && cmake --install "$NAT/libdave-build"
fi
