#!/bin/bash
# Builds Media3's FFmpeg JNI wrapper (ffmpeg_jni.cc, Apache 2.0) into libffmpegJNI.so for each ABI,
# linking the LGPL FFmpeg static libraries built by build-ffmpeg-windows.sh. Same settings as the
# module's CMakeLists.txt; then copies the results into Hew7 TV's jniLibs.
set -eu

ROOT="${ROOT:-$HOME/hew7-build}" # where the NDK and the Media3 checkout live
NDK="$ROOT/ndk/android-ndk-r27d"
TC="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin"
JNI="$ROOT/media/libraries/decoder_ffmpeg/src/main/jni"
APP="$(cd "$(dirname "$0")/../.." && pwd)/app/src/main/jniLibs"
API=26

build() { # abi target extra-ldflags
  local libs="$JNI/ffmpeg/android-libs/$1"
  local out="$ROOT/jni-out/$1"
  mkdir -p "$out" "$APP/$1"
  "$TC/clang++.exe" --target="$2$API" -std=c++11 -O2 -fPIC -fvisibility=hidden -fvisibility-inlines-hidden \
    -fstack-protector-strong -D_FORTIFY_SOURCE=2 \
    -I"$JNI/ffmpeg" -shared -o "$out/libffmpegJNI.so" "$JNI/ffmpeg_jni.cc" \
    "$libs/libswresample.a" "$libs/libavcodec.a" "$libs/libavutil.a" \
    -landroid -llog -static-libstdc++ \
    -Wl,--exclude-libs,ALL -Wl,--no-undefined -Wl,-z,relro -Wl,-z,now -Wl,-z,noexecstack -Wl,--gc-sections \
    -Wl,-z,max-page-size=16384 -Wl,--build-id=sha1 $3
  "$TC/llvm-strip.exe" --strip-unneeded "$out/libffmpegJNI.so"
  cp "$out/libffmpegJNI.so" "$APP/$1/"
  ls -la "$APP/$1/libffmpegJNI.so"
}

build armeabi-v7a armv7a-linux-androideabi ""
build arm64-v8a aarch64-linux-android "-Wl,-Bsymbolic"
