#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
cd "$(dirname "${BASH_SOURCE[0]}")/.."
abis=(arm64-v8a armeabi-v7a x86 x86_64)
if (($#)); then abis=("$@"); fi
td=TMessagesProj/jni/td
ssl=TMessagesProj/jni/third_party/boringssl
ndk=${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT}/ndk/27.2.12479018
llvm=$ndk/toolchains/llvm/prebuilt/linux-x86_64
jobs=${CMAKE_BUILD_PARALLEL_LEVEL:-2}
fail() { echo "ERROR: $*" >&2; exit 1; }
for dir in "$td" "$ssl"; do
    [[ $(git -C "$dir" rev-parse HEAD) == "$(git rev-parse "HEAD:$dir")" ]] || fail "Wrong submodule revision: $dir"
done
pin=$(git -C "$td" rev-parse HEAD)
work=$(mktemp -d "${RUNNER_TEMP:-/tmp}/nerogram-native.XXXXXXXX")
echo "Build directory: $work"
mkdir "$work/td" "$work/ssl"
git -C "$td" archive HEAD | tar -x -C "$work/td"
git -C "$ssl" archive HEAD | tar -x -C "$work/ssl"
cmake -G Ninja -S "$work/td" -B "$work/host" -DTD_GENERATE_SOURCE_FILES=ON
cmake --build "$work/host" --target prepare_cross_compiling --parallel "$jobs"
for abi in "${abis[@]}"; do
    case "$abi" in
        arm64-v8a) triple=aarch64; machine=AArch64 ;;
        armeabi-v7a) triple=arm; machine=ARM ;;
        x86) triple=i686; machine='Intel 80386' ;;
        x86_64) triple=x86_64; machine='Advanced Micro Devices X86-64' ;;
        *) fail "Unsupported ABI: $abi" ;;
    esac
    out=app/src/main/jniLibs/$abi/libtdjni.so
    [[ ! -e $out && ! -L $out ]] || fail "Refusing to overwrite $out"
    zlib=$llvm/sysroot/usr/lib/$triple-linux-android/libz.a
    if [[ $abi == armeabi-v7a ]]; then zlib=$llvm/sysroot/usr/lib/arm-linux-androideabi/libz.a; fi
    [[ -f $zlib ]] || fail "Missing $zlib"
    flags=(-G Ninja -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake"
        -DCMAKE_BUILD_TYPE=Release -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26
        -DANDROID_STL=c++_static -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON)
    libs=$work/ssl-$abi
    cmake "${flags[@]}" -S "$work/ssl" -B "$libs" -DBUILD_TESTING=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON
    cmake --build "$libs" --target crypto ssl --parallel "$jobs"
    cmake "${flags[@]}" -S native -B "$work/$abi" \
        -DTD_GIT_COMMIT_HASH="$pin" -DTD_SOURCE="$work/td" -DZLIB_LIBRARY="$zlib" \
        -DOPENSSL_ROOT_DIR="$work/ssl" -DOPENSSL_INCLUDE_DIR="$work/ssl/include" \
        -DOPENSSL_SSL_LIBRARY="$libs/libssl.a" -DOPENSSL_CRYPTO_LIBRARY="$libs/libcrypto.a"
    cmake --build "$work/$abi" --target tdjni --parallel "$jobs"
    so=$work/$abi/android/libtdjni.so
    readelf=$llvm/bin/llvm-readelf
    "$readelf" -h "$so" | grep -E "Machine: +$machine"
    "$readelf" --dyn-syms -W "$so" | grep -E 'GLOBAL +DEFAULT +[0-9]+ +JNI_OnLoad$'
    "$readelf" -lW "$so" | awk '$1 == "LOAD" { print; n++; if ($NF !~ /^0x0*4000$/) bad=1 } END { exit (!n || bad) }'
    "$readelf" -dW "$so" | awk '/NEEDED/ { print; if ($NF !~ /^\[lib(c|m|dl|log|android)\.so\]$/) bad=1 } END { exit bad }'
    mkdir -p "$(dirname "$out")"
    (set -C; cat "$so" > "$out")
    echo "Built $out"
done
