#!/usr/bin/env bash
# Builds the forwarder for both supported processor types. Needs Go 1.27.5 and an NDK.
# Usage: ANDROID_NDK=<path> native/forwarder/build.sh <output directory>
# The packet lab sets FORWARDER_LIB, FORWARDER_CLASS and FORWARDER_TAGS for its own variant.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "${1:?Give an output directory}"
out=$(cd "$1" && pwd)
lib=${FORWARDER_LIB:-os11forwarder}
: "${ANDROID_NDK:?Set ANDROID_NDK to an installed NDK}"
clang=$(echo "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin)

# Never fetch another Go version, and never change go.mod or go.sum.
export GOTOOLCHAIN=local CGO_ENABLED=1 GOOS=android
export CGO_CFLAGS="-O2 -Wall -Wextra -Werror -DFWD_CLASS=${FORWARDER_CLASS:-com_aaditech_os11shield_Forwarder}"

build() {
    local abi=$1 arch=$2 goarch=$3
    (cd "$here" && GOARCH=$goarch CC=$clang/$arch-linux-android29-clang \
        go build -mod=readonly -trimpath -buildvcs=false -buildmode=c-shared -tags="${FORWARDER_TAGS:-}" \
        -ldflags='-s -w -extldflags=-Wl,-z,max-page-size=16384' -o "$out/$abi/lib$lib.so" .)
    rm -f "$out/$abi/lib$lib.h"
}

build arm64-v8a aarch64 arm64
build x86_64 x86_64 amd64
