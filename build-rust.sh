#!/usr/bin/env bash
set -euo pipefail

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/27.2.12479018}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
if [[ ! -x "$TOOLCHAIN/aarch64-linux-android26-clang" ]]; then
  echo "Android NDK r27c is required. Set ANDROID_NDK_HOME to its root directory." >&2
  exit 2
fi

export CARGO_TARGET_DIR="$PWD/build/rust-target"
for target in armv7-linux-androideabi aarch64-linux-android x86_64-linux-android; do
  underscored="${target//-/_}"
  upper="${underscored^^}"
  if [[ "$target" == armv7-linux-androideabi ]]; then
    linker="$TOOLCHAIN/armv7a-linux-androideabi26-clang"
    abi=armeabi-v7a
  elif [[ "$target" == aarch64-linux-android ]]; then
    linker="$TOOLCHAIN/${target}26-clang"
    abi=arm64-v8a
  else
    linker="$TOOLCHAIN/${target}26-clang"
    abi=x86_64
  fi
  export "CARGO_TARGET_${upper}_LINKER=$linker"
  export "CC_${underscored}=$linker"
  export "AR_${underscored}=$TOOLCHAIN/llvm-ar"
  cargo build --locked --release --target "$target" --manifest-path native/Cargo.toml
  mkdir -p "app/src/main/jniLibs/$abi"
  cp "build/rust-target/$target/release/libfoxhole_android_core.so" \
    "app/src/main/jniLibs/$abi/libfoxhole_android_core.so"
done
