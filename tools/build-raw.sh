#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
ndk=${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r25c or compatible}
host=${NDK_HOST_TAG:-linux-x86_64}
toolchain="$ndk/toolchains/llvm/prebuilt/$host/bin"
build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT
export PATH="$toolchain:$PATH"
if (( $# == 0 )); then
    set -- arm64-v8a armeabi-v7a x86_64 x86
fi
archive="$build/LibRaw-0.22.0.tar.gz"
curl --fail --location --silent --show-error \
    https://codeload.github.com/LibRaw/LibRaw/tar.gz/refs/tags/0.22.0 -o "$archive"
checksum=5a11327a9cef2496d6a4335e8da30a1604460b6c545a30fe7588cf4c00a0fcae
actual=$(openssl dgst -sha256 "$archive")
if [[ ${actual##* } != "$checksum" ]]; then
    echo "LibRaw archive checksum mismatch" >&2
    exit 1
fi
mkdir "$build/tool-aliases"
ln -s "$toolchain/llvm-ar" "$build/tool-aliases/ar"
ln -s "$toolchain/llvm-ranlib" "$build/tool-aliases/ranlib"
export PATH="$build/tool-aliases:$PATH"
for abi in "$@"; do
    case "$abi" in
        arm64-v8a) target=aarch64-linux-android ;;
        armeabi-v7a) target=armv7a-linux-androideabi ;;
        x86_64) target=x86_64-linux-android ;;
        x86) target=i686-linux-android ;;
        *) echo "Unsupported ABI $abi" >&2; exit 1 ;;
    esac
    source="$build/$abi"
    mkdir -p "$source" "$root/app/src/main/jniLibs/$abi"
    tar -xzf "$archive" -C "$source" --strip-components=1
    compiler="$toolchain/${target}26-clang++"
    make -s -C "$source" -j "${RAW_BUILD_JOBS:-8}" -f Makefile.dist lib/libraw.a \
        CXX="$compiler" CFLAGS="-O2 -fPIC -fvisibility=hidden -I. -DUSE_ZLIB"
    "$compiler" -std=c++17 -O2 -shared -static-libstdc++ -fvisibility=hidden -Wl,--exclude-libs,ALL \
        -Wl,-z,max-page-size=16384 -I"$source" "$root/app/src/main/cpp/raw_reference.cpp" \
        "$source/lib/libraw.a" -lz -o "$root/app/src/main/jniLibs/$abi/liba7raw.so"
    llvm-strip --strip-unneeded "$root/app/src/main/jniLibs/$abi/liba7raw.so"
done
