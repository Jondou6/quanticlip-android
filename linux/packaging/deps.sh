#!/bin/sh
# Builds the encoders from source into $1: libvpx for VP9 pictures (BSD) and a cut-down FFmpeg for the sound (LGPL, kept as separate shared libraries).
set -e
OUT=$(mkdir -p "$1" && cd "$1" && pwd); [ -f "$OUT/done" ] && exit 0; W=${DEPS_WORK:-/tmp/qc-deps}; mkdir -p "$W"; cd "$W"
get() { [ -f "$2" ] || curl -fsSL --retry 4 -o "$2" "$1"; echo "$3  $2" | sha256sum -c - >/dev/null || { echo "Wrong checksum: $2"; exit 1; }; }
get https://github.com/cisco/openh264/archive/refs/tags/v2.4.1.tar.gz openh264.tar.gz 8ffbe944e74043d0d3fb53d4a2a14c94de71f58dbea6a06d0dc92369542958ea
get https://github.com/webmproject/libvpx/archive/refs/tags/v1.15.0.tar.gz libvpx.tar.gz e935eded7d81631a538bfae703fd1e293aad1c7fd3407ba00440c95105d2011e
get https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n7.1.tar.gz ffmpeg.tar.gz 7ddad2d992bd250a6c56053c26029f7e728bebf0f37f80cf3f8a0e6ec706431a
get https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64 runtime 2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d
mkdir -p oh ff vpx "$OUT/include/wels" "$OUT/lib" "$OUT/licences"; tar xzf openh264.tar.gz -C oh --strip-components=1; tar xzf libvpx.tar.gz -C vpx --strip-components=1; tar xzf ffmpeg.tar.gz -C ff --strip-components=1; J=$(nproc)
cp oh/codec/api/wels/*.h "$OUT/include/wels" # only the description of the interface: QuantiClip never carries an H.264 encoder
(cd vpx && ./configure --prefix="$OUT" --target=x86_64-linux-gcc --enable-pic --disable-vp8 --enable-realtime-only --enable-runtime-cpu-detect --disable-examples --disable-tools --disable-docs --disable-unit-tests --disable-webm-io >/dev/null && make -j"$J" >/dev/null 2>&1 && make install >/dev/null 2>&1 && cp LICENSE "$OUT/licences/libvpx.txt")
(cd ff && ./configure --prefix="$OUT" --disable-everything --disable-programs --disable-doc --disable-avformat --disable-avdevice --disable-avfilter --disable-swscale --disable-swresample --disable-postproc --disable-network --disable-autodetect --disable-static --enable-shared --enable-encoder=aac --enable-decoder=aac --build-suffix=-qc > configure.log && grep -q '^License: LGPL' configure.log && make -j"$J" >/dev/null 2>&1 && make install >/dev/null 2>&1 && cp COPYING.LGPLv2.1 "$OUT/licences/FFmpeg-LGPL-2.1.txt")
cp runtime "$OUT/runtime"; cp ffmpeg.tar.gz "$OUT/licences/ffmpeg-7.1-source.tar.gz"; touch "$OUT/done"
