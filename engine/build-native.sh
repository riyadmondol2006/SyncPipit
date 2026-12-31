#!/usr/bin/env bash
# Builds libsyncpipit.so (rclone + JNI bridge) for the requested ABIs.
# Usage: engine/build-native.sh [abi ...]     default: arm64-v8a armeabi-v7a x86_64
# Needs: Go (version from go.mod), Android NDK via ANDROID_NDK_HOME or ANDROID_HOME.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
src="$here/src/main/go"
out="${SYNCPIPIT_JNI_OUT:-$here/src/main/jniLibs}"
api=26
ndk_version="28.2.13676358"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/$ndk_version}"
[ -d "$ndk" ] || { echo "NDK not found at $ndk" >&2; exit 1; }
command -v go >/dev/null || { echo "Go is not on PATH" >&2; exit 1; }
bin="$ndk/toolchains/llvm/prebuilt/$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64/bin"
[ $# -gt 0 ] || set -- arm64-v8a armeabi-v7a x86_64

for abi in "$@"; do
  case "$abi" in
    arm64-v8a)   goarch=arm64; goarm="";  triple=aarch64-linux-android ;;
    armeabi-v7a) goarch=arm;   goarm=7;   triple=armv7a-linux-androideabi ;;
    x86_64)      goarch=amd64; goarm="";  triple=x86_64-linux-android ;;
    *) echo "unknown ABI $abi" >&2; exit 1 ;;
  esac
  echo "building $abi"
  mkdir -p "$out/$abi"
  ( cd "$src" && CGO_ENABLED=1 GOOS=android GOARCH=$goarch GOARM=$goarm \
      CC="$bin/${triple}${api}-clang" \
      CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384" \
      go build -buildmode=c-shared -trimpath -buildvcs=false -tags "noselfupdate" \
        -ldflags "-s -w -buildid= -extldflags=-Wl,-soname,libsyncpipit.so" \
        -o "$out/$abi/libsyncpipit.so" . )
  rm -f "$out/$abi/libsyncpipit.h"
  "$bin/llvm-strip" --strip-unneeded "$out/$abi/libsyncpipit.so"
done
ls -l "$out"/*/libsyncpipit.so
