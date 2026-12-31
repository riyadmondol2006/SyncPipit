#!/usr/bin/env bash
# Puts the engine built by the earlier jobs in place and installs the SDK parts the app needs.
set -euo pipefail
for abi in arm64-v8a armeabi-v7a x86_64; do
  mkdir -p "engine/src/main/jniLibs/$abi"
  mv "artifacts/engine-$abi/libsyncpipit.so" "engine/src/main/jniLibs/$abi/"
done
set +o pipefail # "yes" is cut off on purpose
yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install "platforms;android-37.2" "build-tools;37.0.0" > /dev/null
