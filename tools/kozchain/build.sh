#!/bin/sh
# Build the PMX110 chain.  Usage: build.sh [NDK_ROOT]
set -eu
ROOT=$(cd "$(dirname "$0")" && pwd)
NDK=${1:-${ANDROID_NDK_HOME:-/opt/android-sdk/ndk/28.2.13676358}}
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
[ -x "$CC" ] || CC="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android29-clang.cmd"

# The build id must never drift from the APK that ships it again: take it
# from the environment, else the build_id file, and always print it.
TAG=${KOZ_BUILD:-$(cat "$ROOT/build_id" 2>/dev/null || echo dev)}
TAG=$(printf '%s' "$TAG" | tr -d '\r\n')
echo "kozchain build id: $TAG"

"$CC" -O2 -static -Wall -Wextra -DKOZ_BUILD="\"$TAG\"" -I "$ROOT" \
    "$ROOT/main.c" "$ROOT/cmd_chain.c" "$ROOT/pair.c" "$ROOT/uhid.c" \
    "$ROOT/anchor.c" "$ROOT/spray.c" "$ROOT/fake.c" "$ROOT/chain.c" \
    "$ROOT/uinput.c" "$ROOT/ksu.c" -o "$ROOT/kozchain"
chmod 755 "$ROOT/kozchain"
ls -l "$ROOT/kozchain"
