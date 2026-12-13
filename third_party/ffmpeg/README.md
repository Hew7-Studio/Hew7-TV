# FFmpeg sound decoders in Hew7 TV

Hew7 TV ships a small part of [FFmpeg](https://ffmpeg.org) so it can play DTS and Dolby TrueHD
sound (and Dolby Digital / Digital Plus as a backup), and the MPEG sound (MP2) many broadcast
channels use, when neither the TV nor a connected soundbar can decode it. The TV's own decoders, and sending the sound to the soundbar untouched, are always
tried first.

## Licence

- **FFmpeg** is licensed under the **GNU Lesser General Public License, version 2.1 or later**
  ([COPYING.LGPLv2.1](COPYING.LGPLv2.1)). It is built **without** `--enable-gpl` and
  **without** `--enable-nonfree`, so no GPL or non-free code is included.
- FFmpeg is compiled into its own library, `libffmpegJNI.so` (in `app/src/main/jniLibs`), which
  the app loads at run time. It is separate from Hew7 TV's own code (GPL-3.0-only with additional terms).
- The JNI wrapper (`ffmpeg_jni.cc`) and the Java classes in
  `app/src/main/java/androidx/media3/decoder/ffmpeg` come from
  [AndroidX Media 1.11.1](https://github.com/androidx/media/tree/1.11.1/libraries/decoder_ffmpeg)
  and are licensed under the Apache License 2.0.

## Exact source

| Part | Source |
|---|---|
| FFmpeg | `https://git.ffmpeg.org/ffmpeg.git`, branch `release/7.1`, commit `2f5e4b9521db2ae309e5c2dd6e409fab27e1ad99` |
| JNI wrapper | `https://github.com/androidx/media`, tag `1.11.1` (commit `8c6678b657ede1e7883fc164ef73ed483c7796c3`), `libraries/decoder_ffmpeg/src/main/jni` |
| Compiler | Android NDK r27d (Windows), API level 26; FFmpeg's build-time helper programs with MSYS2's gcc (none of it ships) |

Decoders enabled: `ac3 eac3 dca truehd mlp mp3` (`dca` is DTS; TrueHD needs `mlp`; `mp3` reads
MPEG sound layers 1, 2 and 3). Everything else in
FFmpeg is disabled (`--disable-everything`), along with avformat, avfilter, avdevice and swscale.

## Rebuilding (and replacing FFmpeg)

The LGPL lets you change FFmpeg and use your version with Hew7 TV. To rebuild:

1. Put the Android NDK r27d in `$ROOT/ndk/android-ndk-r27d` (default `ROOT` is `~/hew7-build`), and MSYS2's gcc in
   `C:/msys64/ucrt64/bin` (or set `HOST_CC`): FFmpeg 7 builds a few helper programs while it builds.
2. Check out AndroidX Media `1.11.1` into `$ROOT/media`, and FFmpeg (the commit above, or your own
   version) into `$ROOT/media/libraries/decoder_ffmpeg/src/main/jni/ffmpeg`.
3. In Git Bash, run `build-ffmpeg-windows.sh`, then `build-jni-windows.sh`. The second copies the
   new `libffmpegJNI.so` files into `app/src/main/jniLibs`; then build the app as usual.

On Linux or macOS, Media3's own `build_ffmpeg.sh` produces the same libraries.
