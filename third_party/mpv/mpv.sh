#!/bin/bash
# LGPL libmpv for Hew7 TV: no GPL parts, no scripting (Lua/JavaScript), no discs or archives,
# no stand-alone player. Direct3D 11 output, hardware decoding, libplacebo and libass are kept.
set -e
export PATH=/ucrt64/bin:$PATH
export PKG_CONFIG_PATH=$HOME/build/out/lib/pkgconfig
# Meson looks up optional libraries through CMake too, which needs the Windows home folder.
export USERPROFILE="$(cygpath -w "$HOME")"
cd ~/build/mpv
rm -rf build
meson setup build --prefix=$HOME/build/out --buildtype=release \
  -Dlibmpv=true -Dcplayer=false -Dgpl=false -Dtests=false \
  -Dlua=disabled -Djavascript=disabled -Dlibarchive=disabled -Dlibbluray=disabled \
  -Ddvdnav=disabled -Dcdda=disabled -Drubberband=disabled -Dvapoursynth=disabled \
  -Djpeg=disabled -Dlibavdevice=disabled -Dmanpage-build=disabled -Dhtml-build=disabled \
  -Dd3d11=enabled -Dd3d-hwaccel=enabled -Dlcms2=enabled \
  -Duchardet=enabled -Dshaderc=enabled -Dspirv-cross=enabled
meson compile -C build
meson install -C build
echo MPV_DONE
