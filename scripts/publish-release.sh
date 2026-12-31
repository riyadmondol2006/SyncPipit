#!/usr/bin/env bash
# Checks the signed APKs, then publishes them as the GitHub release v<version>.
# The in-app updater relies on these file names and on SHA256SUMS.txt.
set -euo pipefail
version="$1"
expected_cert="e443c869aacc205d6c41c917f94a6a83be4c0053c24b0d246cc774ff75135197"
apks="app/build/outputs/apk/release"
out="$(mktemp -d)"
apksigner="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner"

for abi in arm64-v8a armeabi-v7a x86_64 universal; do
  apk="$apks/app-$abi-release.apk"
  cert="$("$apksigner" verify --print-certs "$apk" | sed -n 's/^.*certificate SHA-256 digest: //p' | sort -u)"
  if [ "$cert" != "$expected_cert" ]; then
    echo "$apk is signed with an unexpected certificate: $cert" >&2
    exit 1
  fi
  cp "$apk" "$out/SyncPipit-$version-$abi.apk"
done
(cd "$out" && sha256sum ./*.apk | sed 's#\./##' > SHA256SUMS.txt)

previous="$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null || true)"
{
  echo "## What changed"
  echo
  git log --no-merges --pretty='- %s' ${previous:+"$previous"..}HEAD | head -40
  echo
  echo "## Which file do I need?"
  echo
  echo "| File | For |"
  echo "|---|---|"
  echo "| \`SyncPipit-$version-arm64-v8a.apk\` | almost every phone from 2017 on |"
  echo "| \`SyncPipit-$version-armeabi-v7a.apk\` | older 32-bit phones |"
  echo "| \`SyncPipit-$version-x86_64.apk\` | emulators and Chromebooks |"
  echo "| \`SyncPipit-$version-universal.apk\` | any device, larger download |"
  echo
  echo "Needs Android 8.0 or later. Signing certificate SHA-256: \`$expected_cert\`"
} > "$out/notes.md"

gh release create "v$version" "$out"/*.apk "$out/SHA256SUMS.txt" \
  --target "$(git rev-parse HEAD)" --title "SyncPipit $version" --notes-file "$out/notes.md" --latest
