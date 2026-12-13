#!/usr/bin/env bash
# Builds WebRTC audio processing (AEC3) as static libraries.
#
# Usage: tools/build-webrtc-apm.sh <android|host> [abi]
#   android: cross-compiles with the NDK (ANDROID_NDK_HOME or $ANDROID_HOME/ndk/<NDK_VERSION>).
#   host:    builds for this machine (used by the native unit tests).
# Output: third_party/webrtc-apm/<target>/{include,lib}. Idempotent: skips when already built.
set -euo pipefail

APM_TAG="v2.1"
APM_COMMIT="846fe90a289f58b7c9303a635142aa2c7caa93e5"
APM_REPO="https://gitlab.freedesktop.org/pulseaudio/webrtc-audio-processing.git"
NDK_VERSION="${NDK_VERSION:-29.0.14206865}"
MIN_SDK="${MIN_SDK:-26}"

mode="${1:?usage: $0 <android|host> [abi]}"
abi="${2:-arm64-v8a}"
root="$(cd "$(dirname "$0")/.." && pwd)"
work="$root/third_party/.build"
target="$([ "$mode" = android ] && echo "$abi" || echo host)"
out="$root/third_party/webrtc-apm/$target"
stamp="$out/.stamp-$APM_COMMIT"

if [ -f "$stamp" ]; then
  echo "webrtc-apm ($target) up to date"
  exit 0
fi

command -v meson > /dev/null || { echo "meson not found (pip install meson ninja)"; exit 1; }
command -v ninja > /dev/null || { echo "ninja not found (pip install meson ninja)"; exit 1; }

src="$work/src"
if [ ! -d "$src/.git" ]; then
  rm -rf "$src"
  git clone --quiet --depth 1 --branch "$APM_TAG" "$APM_REPO" "$src"
fi
test "$(git -C "$src" rev-parse HEAD)" = "$APM_COMMIT" || { echo "unexpected upstream commit"; exit 1; }

build="$work/build-$target"
rm -rf "$build" "$out"
setup_args=(
  --buildtype=release
  --default-library=static
  --prefix="$out"
  --libdir=lib
  -Db_ndebug=true
  -Dcpp_std=c++17
)

if [ "$mode" = android ]; then
  ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:?ANDROID_HOME not set}/ndk/$NDK_VERSION}"
  toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
  case "$abi" in
    arm64-v8a) triple=aarch64-linux-android; family=aarch64 ;;
    x86_64) triple=x86_64-linux-android; family=x86_64 ;;
    *) echo "unsupported abi $abi"; exit 1 ;;
  esac
  cross="$work/cross-$abi.ini"
  cat > "$cross" <<CROSS
[binaries]
c = '$toolchain/${triple}${MIN_SDK}-clang'
cpp = '$toolchain/${triple}${MIN_SDK}-clang++'
ar = '$toolchain/llvm-ar'
strip = '$toolchain/llvm-strip'

[built-in options]
c_args = ['-fPIC', '-ffunction-sections', '-fdata-sections']
cpp_args = ['-fPIC', '-ffunction-sections', '-fdata-sections']

[host_machine]
system = 'android'
cpu_family = '$family'
cpu = '$family'
endian = 'little'
CROSS
  setup_args+=(--cross-file "$cross" -Dgnustl=disabled)
else
  # Upstream headers miss <cstdint>; GCC's libstdc++ no longer pulls it in transitively.
  setup_args+=(-Dc_args=-fPIC "-Dcpp_args=['-fPIC', '-include', 'cstdint']")
fi

# Logs stay quiet on success but are dumped on failure (CI has no other way to see them).
run_logged() {
  local log="$1"
  shift
  "$@" > "$log" 2>&1 || { echo "failed: $*"; tail -n 80 "$log"; exit 1; }
}
run_logged "$work/setup-$target.log" meson setup "$build" "$src" "${setup_args[@]}" --wrap-mode=default
run_logged "$work/ninja-$target.log" ninja -C "$build"
meson install -C "$build" --no-rebuild > /dev/null

# Bundled abseil is not installed by meson, and its build-tree archives are thin (they only
# reference object files). Repack each one as a regular archive next to the APM library.
ar_tool="${AR_TOOL:-ar}"
[ "$mode" = android ] && ar_tool="$toolchain/llvm-ar"
while IFS= read -r thin; do
  name="$(basename "$thin")"
  (cd "$(dirname "$thin")" && "$ar_tool" t "$name" | xargs "$ar_tool" rcs "$out/lib/$name")
done < <(find "$build/subprojects" -name 'libabsl*.a')
touch "$stamp"
echo "webrtc-apm ($target) built in $out"
