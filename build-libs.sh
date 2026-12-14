#!/usr/bin/env bash
# Rebuild libcombinedsdk.so for all ABIs and stage into combinedsdk jniLibs.
# Requires Rust + Android NDK. Set ANDROID_NDK_HOME (default: latest in ~/Android/Sdk/ndk).
set -euo pipefail
cd "$(dirname "$0")/rust-core"
CARGO="${CARGO:-$HOME/.cargo/bin/cargo}"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$HOME"/Android/Sdk/ndk/*/ | sort -V | tail -1)}"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android21-clang"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/armv7a-linux-androideabi21-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android21-clang"
for target in aarch64-linux-android armv7-linux-androideabi x86_64-linux-android; do
  "$CARGO" build --release --target "$target"
done
mkdir -p ../combinedsdk/src/main/jniLibs/{arm64-v8a,armeabi-v7a,x86_64}
cp target/aarch64-linux-android/release/libcombinedsdk.so ../combinedsdk/src/main/jniLibs/arm64-v8a/
cp target/armv7-linux-androideabi/release/libcombinedsdk.so ../combinedsdk/src/main/jniLibs/armeabi-v7a/
cp target/x86_64-linux-android/release/libcombinedsdk.so ../combinedsdk/src/main/jniLibs/x86_64/
echo "Native libraries staged into combinedsdk/src/main/jniLibs/"
