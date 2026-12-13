#!/bin/bash
# LGPL FFmpeg for Hew7 TV's libmpv: no GPL, no non-free, no capture devices or encoders, and only the
# http, tcp and crypto protocols (all mpv ever gets is a relay address on 127.0.0.1). RTSP, SDP, SAP and
# RTP formats are left out too, since they'd bring in UDP.
set -e
export PATH=/ucrt64/bin:$PATH
cd ~/build
rm -rf ffmpeg-7.1.2 && tar xf ffmpeg-7.1.2.tar.xz && cd ffmpeg-7.1.2
./configure --prefix=$HOME/build/out --enable-shared --disable-static \
  --disable-programs --disable-doc --disable-debug --disable-autodetect \
  --disable-avdevice --disable-devices --disable-encoders --disable-muxers \
  --disable-protocols --enable-protocol=http,tcp,crypto \
  --disable-demuxer=rtsp,sdp,sap,rtp --disable-protocol=rtp,udp,udplite,srtp \
  --disable-iconv \
  --enable-network --enable-w32threads --enable-d3d11va --enable-dxva2 \
  --enable-libdav1d --enable-zlib \
  --extra-ldflags=-static-libgcc
grep -E "^CONFIG_.*_PROTOCOL=yes|^CONFIG_GPL|^CONFIG_NONFREE" ffbuild/config.mak
make -j$(nproc)
make install
echo FFMPEG_DONE
