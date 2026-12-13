# libmpv for Hew7 TV on Windows

The Windows player uses libmpv (mpv 0.41.0) built **LGPL-only** (`-Dgpl=false`), on an FFmpeg 7.1.2
built LGPL-only with only the `http`, `tcp` and `crypto` protocols and no capture devices or encoders.
The built DLLs are not kept in git; `desktop/packaging/mpv` holds them for packaging.

## Rebuilding

1. Install MSYS2 (UCRT64) and, with pacman, the compiler and mpv's libraries:
   `make git patch mingw-w64-ucrt-x86_64-{gcc,meson,ninja,pkgconf,nasm,cmake,python,libass,freetype,harfbuzz,fribidi,libplacebo,lcms2,shaderc,spirv-cross,vulkan-headers,vulkan-loader,zlib,libiconv,dav1d,uchardet}`
2. Download `ffmpeg-7.1.2.tar.xz` and its `.asc` from ffmpeg.org into `~/build`, and verify it with
   FFmpeg's release key (fingerprint `FCF9 86EA 15E6 E293 A564 4F10 B432 2F04 D676 58D8`).
3. `git clone --depth 1 --branch v0.41.0 https://github.com/mpv-player/mpv.git ~/build/mpv`
4. Run `ffmpeg.sh`, then `mpv.sh` (both here).
5. Copy `~/build/out/bin/libmpv-2.dll` and every non-Windows DLL `ldd` lists for it into
   `desktop/packaging/mpv`.

Licences of everything shipped are listed in `desktop/packaging/licences/THIRD_PARTY.txt`.
