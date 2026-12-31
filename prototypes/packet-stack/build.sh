#!/usr/bin/env bash
# Builds both forwarders for the lab app. Needs Go, Rust with the two Android targets, and an NDK.
# Usage: ANDROID_NDK=<path> prototypes/packet-stack/build.sh [output directory]
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
out=${1:-$here/app/build/native}
: "${ANDROID_NDK:?Set ANDROID_NDK to an installed NDK}"
clang=$(echo "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)

# Read by smoltcp at build time. Its defaults cannot reassemble a datagram larger than 1500 bytes.
export SMOLTCP_REASSEMBLY_BUFFER_SIZE=65535 SMOLTCP_REASSEMBLY_BUFFER_COUNT=8
export SMOLTCP_FRAGMENTATION_BUFFER_SIZE=65535 SMOLTCP_ASSEMBLER_MAX_SEGMENT_COUNT=32
export CARGO_TARGET_DIR=${CARGO_TARGET_DIR:-$here/rust/target}

build() {
    local abi=$1 arch=$2 goarch=$3
    local cc=$clang/$arch-linux-android29-clang
    mkdir -p "$out/$abi"
    (cd "$here/go" && CGO_ENABLED=1 GOOS=android GOARCH=$goarch CC=$cc \
        go build -trimpath -buildmode=c-shared -ldflags='-s -w -extldflags=-Wl,-z,max-page-size=16384' \
        -o "$out/$abi/libfwd_gvisor.so" .)
    rm -f "$out/$abi/libfwd_gvisor.h"
    (cd "$here/rust" && cargo build --quiet --release --locked --target "$arch-linux-android")
    "$cc" -shared -O2 -Wall -Wextra -Werror -s -Wl,--gc-sections,--no-undefined,-z,max-page-size=16384 \
        -Wl,-soname,libfwd_smoltcp.so -o "$out/$abi/libfwd_smoltcp.so" \
        "$here/jni.c" "$CARGO_TARGET_DIR/$arch-linux-android/release/libpacketlab.a" -ldl -lm
}

build arm64-v8a aarch64 arm64
build x86_64 x86_64 amd64
ls -l "$out"/*/*.so
