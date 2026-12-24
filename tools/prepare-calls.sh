#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
file=app/libs/tgcalls-android.aar
digest=e2df455a2e8aa37c676e8ac2916d68df2f70cd7edbd451abef281682cc0f0689
verify() { printf '%s  %s\n' "$digest" "$1" | sha256sum -c -; }
if [[ -e $file ]]; then verify "$file"; exit; fi
mkdir -p app/libs
part=$(mktemp app/libs/tgcalls.XXXXXXXX)
curl --fail --silent --show-error --location --retry 3 --proto '=https' -o "$part" \
  https://github.com/krotmonty/tgcalls-android-prebuilt/releases/download/tgcalls-aar-v1/tgcalls-android.aar
verify "$part"
mv -n "$part" "$file"
verify "$file"
