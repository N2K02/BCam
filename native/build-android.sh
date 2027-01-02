#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export CARGO_TARGET_DIR="$PWD/target"
output="$(realpath -m "$1")"
ndk_version=28.2.13676358
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
ndk="${N2K02_NDK_DIR:-$sdk/ndk/$ndk_version}"
if [[ ! -f "$ndk/source.properties" ]]; then
  [[ -n "$sdk" ]] || { echo "ANDROID_HOME required for native build"; exit 1; }
  if [[ "${CI:-}" != true ]]; then
    echo "Install Android NDK $ndk_version and set ANDROID_HOME"; exit 1
  fi
  "$sdk/cmdline-tools/latest/bin/sdkmanager" "ndk;$ndk_version"
fi
grep -Eq '^Pkg.Revision[[:space:]]*=[[:space:]]*28\.2\.13676358[[:space:]]*$' "$ndk/source.properties"
# On hosted CI, provision the exact toolchain in the isolated runner's Rust installation.
if [[ "${CI:-}" == true ]]; then
  rustup toolchain install 1.101.0 --profile minimal
  rustup target add --toolchain 1.101.0 aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
fi
rustc --version | grep -E '^rustc 1\.101\.0 '
case "$(uname -s)" in
 Linux) host=linux-x86_64;;
 Darwin) host=darwin-x86_64;;
 *) echo "Unsupported native build host"; exit 1;;
esac
bin="$ndk/toolchains/llvm/prebuilt/$host/bin"
cargo test --locked --offline
mkdir -p "$output"
for entry in "arm64-v8a:aarch64-linux-android:aarch64-linux-android" "armeabi-v7a:armv7-linux-androideabi:armv7a-linux-androideabi" "x86_64:x86_64-linux-android:x86_64-linux-android" "x86:i686-linux-android:i686-linux-android"; do
 IFS=: read -r abi target cc <<<"$entry"
 linker="$bin/${cc}26-clang"
 # Each final JNI shared object links only used sections from the local static Rust library.
 key="$(printf '%s' "$target" | tr '[:lower:]-' '[:upper:]_')"
 env "CARGO_TARGET_${key}_LINKER=$linker" cargo build --locked --offline --release --target "$target"
 mkdir -p "$output/$abi"
 "$linker" -shared -fPIC -O2 -Wall -Wextra -Werror -fvisibility=hidden \
   -Wl,--gc-sections,-z,max-page-size=16384,-z,common-page-size=16384,--exclude-libs,ALL \
   jni.c "target/$target/release/libapp_native.a" -llog -ldl -lm -ljnigraphics \
   -o "$output/$abi/libn2k02_app_native.so"
 "$bin/llvm-strip" --strip-unneeded "$output/$abi/libn2k02_app_native.so"
 "$bin/llvm-readelf" -lW "$output/$abi/libn2k02_app_native.so" | awk '$1=="LOAD" { seen++; if ($NF!="0x4000" && $NF!="0x10000") bad=1 } END { exit(!seen || bad) }'
done
