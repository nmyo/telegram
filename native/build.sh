#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C

cd "$(dirname "${BASH_SOURCE[0]}")/.."
abi=arm64-v8a
jni=TMessagesProj/jni
td=$jni/td
ssl=$jni/third_party/boringssl
libs=$jni/prebuild/lib/$abi
ndk=${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT}/ndk/27.2.12479018
llvm=$ndk/toolchains/llvm/prebuilt/linux-x86_64
zlib=$llvm/sysroot/usr/lib/aarch64-linux-android/libz.a
out=app/src/main/jniLibs/$abi/libtdjni.so
jobs=${CMAKE_BUILD_PARALLEL_LEVEL:-2}

fail() { echo "ERROR: $*" >&2; exit 1; }
[[ ! -e $out && ! -L $out ]] || fail "Refusing to overwrite $out"
for file in "$ndk/build/cmake/android.toolchain.cmake" "$zlib" "$td/CMakeLists.txt" \
            "$ssl/include/openssl/ssl.h" "$libs/libssl.a" "$libs/libcrypto.a"; do
    [[ -f $file ]] || fail "Missing $file"
done
for dir in "$td" "$ssl"; do
    [[ $(git -C "$dir" rev-parse HEAD) == "$(git rev-parse "HEAD:$dir")" ]] || fail "Wrong submodule revision: $dir"
done

pin=$(git -C "$td" rev-parse HEAD)

# TDLib generates files inside its source tree. Use isolated, pinned inputs.
work=$(mktemp -d "${RUNNER_TEMP:-/tmp}/nerogram-native.XXXXXXXX")
echo "Build directory: $work"
mkdir "$work/td" "$work/ssl"
git -C "$td" archive HEAD | tar -x -C "$work/td"
git -C "$ssl" archive HEAD include | tar -x -C "$work/ssl"
git archive "HEAD:$libs" libssl.a libcrypto.a | tar -x -C "$work/ssl"

cmake -G Ninja -S "$work/td" -B "$work/host" -DTD_GENERATE_SOURCE_FILES=ON
cmake --build "$work/host" --target prepare_cross_compiling --parallel "$jobs"

cmake -G Ninja -S native -B "$work/$abi" \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DCMAKE_BUILD_TYPE=Release -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-21 \
    -DANDROID_STL=c++_static -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DTD_GIT_COMMIT_HASH="$pin" -DTD_SOURCE="$work/td" -DZLIB_LIBRARY="$zlib" \
    -DOPENSSL_ROOT_DIR="$work/ssl" -DOPENSSL_INCLUDE_DIR="$work/ssl/include" \
    -DOPENSSL_SSL_LIBRARY="$work/ssl/libssl.a" -DOPENSSL_CRYPTO_LIBRARY="$work/ssl/libcrypto.a"
cmake --build "$work/$abi" --target tdjni --parallel "$jobs"

so=$work/$abi/android/libtdjni.so
readelf=$llvm/bin/llvm-readelf
"$readelf" -h "$so" | grep -E 'Machine: +AArch64'
"$readelf" --dyn-syms -W "$so" | grep -E 'GLOBAL +DEFAULT +[0-9]+ +JNI_OnLoad$'
"$readelf" -lW "$so" | awk '$1 == "LOAD" { print; n++; if ($NF !~ /^0x0*4000$/) bad=1 } END { exit (!n || bad) }'
"$readelf" -dW "$so" | awk '/NEEDED/ { print; if ($NF !~ /^\[lib(c|m|dl|log|android)\.so\]$/) bad=1 } END { exit bad }'

mkdir -p "$(dirname "$out")"
(set -C; cat "$so" > "$out")
echo "Built $out"
