#!/bin/bash
# Builds FFmpeg's audio decoders for Hew7 TV on Windows (Git Bash + the Windows NDK).
# Same options as Media3's build_ffmpeg.sh: LGPL only (no --enable-gpl, no --enable-nonfree),
# static libraries, nothing but the decoders listed below.
set -eu

ROOT="${ROOT:-$HOME/hew7-build}" # where the NDK and the Media3 checkout live
NDK="$ROOT/ndk/android-ndk-r27d"
TC="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin"
FFMPEG="$ROOT/media/libraries/decoder_ffmpeg/src/main/jni/ffmpeg"
API=26 # Hew7 TV's minSdk
DECODERS="ac3 eac3 dca truehd mlp mp3"
export PATH="$NDK/prebuilt/windows-x86_64/bin:$PATH" # the NDK's make
# FFmpeg 7 also builds a few helper programs that run on this PC while building: they need a C
# compiler for Windows (MSYS2's gcc; HOST_CC to use another). Nothing it builds goes into the app.
HOST_CC="${HOST_CC:-/c/msys64/ucrt64/bin/gcc.exe}"
export PATH="$PATH:$(dirname "$HOST_CC")"
# configure needs a temp folder with a Unix-style path (Windows paths lose their backslashes).
export TMPDIR="$ROOT/tmp" TEMP="$ROOT/tmp" TMP="$ROOT/tmp"; mkdir -p "$TMPDIR"

COMMON="--target-os=android --enable-cross-compile --enable-static --disable-shared --disable-doc
  --disable-programs --disable-everything --disable-avdevice --disable-avformat --disable-swscale
  --disable-postproc --disable-avfilter --disable-symver --enable-swresample --disable-v4l2-m2m
  --disable-vulkan --disable-debug --pkg-config=false
  --host-cc=$HOST_CC --nm=$TC/llvm-nm.exe --ar=$TC/llvm-ar.exe --ranlib=$TC/llvm-ranlib.exe --strip=$TC/llvm-strip.exe"
for d in $DECODERS; do COMMON="$COMMON --enable-decoder=$d"; done

build() { # abi arch cpu target extra-cflags extra-ldflags
  echo "=== $1"
  cd "$FFMPEG"
  ./configure --libdir="android-libs/$1" --arch="$2" --cpu="$3" \
    --cc="$TC/clang.exe" --cxx="$TC/clang++.exe" --ld="$TC/clang.exe" \
    --extra-cflags="--target=$4$API $5" --extra-ldflags="--target=$4$API $6" \
    $COMMON
  make -j"$(nproc)"
  make install-libs
  make clean
}

build armeabi-v7a arm armv7-a armv7a-linux-androideabi "-march=armv7-a -mfloat-abi=softfp" "-Wl,--fix-cortex-a8"
build arm64-v8a aarch64 armv8-a aarch64-linux-android "" ""
echo "=== done"
ls -la "$FFMPEG/android-libs"/*
