#!/usr/bin/env bash
set -euo pipefail

# Include the JNI tree (including gitlinks), build logic and native toolchain pins.
inputs=$({
  git ls-tree HEAD TMessagesProj/jni .gitmodules TMessagesProj_AppStandalone/build.gradle build.gradle buildSrc gradle gradle.properties settings.gradle
  git hash-object TMessagesProj/build.gradle
} | sha256sum | cut -d' ' -f1)
base=7820f7daff76bc6723177cff29e674ebd0c9ce3e5b7ef421b91a2f363696f070
root="$RUNNER_TEMP/native-release"
abi=arm64-v8a
libs=(libtmessages.49.so libtwidget.so)

case "$1" in
  key)
    echo "key=standalone-jni-v1-$inputs" >> "$GITHUB_OUTPUT"
    ;;
  restore)
    if [[ ! -d "$root" && "$inputs" == "$base" ]]; then
      apk="$RUNNER_TEMP/baseline.apk"
      if curl -fsSL --retry 2 --max-time 60 -o "$apk" https://github.com/nmyo/telegram/releases/download/nmyo-v13.4.6.7/Nmyo-arm64.apk &&
         echo "c0840f20c8e49124fb08c7fc56f2941f896cf9050d1c6bf55c700239eed931e4  $apk" | sha256sum -c -; then
        bash "$0" extract "$apk"
      fi
    fi
    if [[ -d "$root" ]]; then
      (cd "$root/$abi" && sha256sum -c ../SHA256SUMS)
      echo "ready=true" >> "$GITHUB_OUTPUT"
    else
      echo "ready=false" >> "$GITHUB_OUTPUT"
    fi
    ;;
  extract|verify)
    dir="$RUNNER_TEMP/check-$1"
    mkdir -p "$dir/$abi"
    python3 - "$2" "$dir/$abi" "${libs[@]}" <<'PY'
from pathlib import Path
import sys, zipfile
out = Path(sys.argv[2])
with zipfile.ZipFile(sys.argv[1]) as apk:
    for name in sys.argv[3:]:
        data = apk.read(f'lib/{out.name}/{name}')
        if data[:6] != b'\x7fELF\x02\x01' or data[16:20] != b'\x03\x00\xb7\x00':
            raise SystemExit(f'Invalid ARM64 shared library: {name}')
        (out / name).write_bytes(data)
PY
    if [[ "$1" == extract ]]; then
      (cd "$dir/$abi" && sha256sum "${libs[@]}" > ../SHA256SUMS)
      mv "$dir" "$root"
    else
      (cd "$dir/$abi" && sha256sum -c "$root/SHA256SUMS")
    fi
    ;;
  *) exit 2 ;;
esac
