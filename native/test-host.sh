#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export CARGO_TARGET_DIR="$PWD/target"
out="$(realpath -m "$1")"
[[ "$(uname -s)" == Linux && -n "${JAVA_HOME:-}" ]] || { echo 'Linux and JAVA_HOME required for native host test'; exit 1; }
rustc --version | grep -E '^rustc 1\.101\.0 '
cargo build --release --locked --offline
mkdir -p "$out"
cc -shared -fPIC -O2 -Wall -Wextra -Werror -fvisibility=hidden \
  -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
  -Wl,--gc-sections,--exclude-libs,ALL jni.c target/release/libapp_native.a \
  -ldl -lm -lpthread -o "$out/libn2k02_app_native.so"
