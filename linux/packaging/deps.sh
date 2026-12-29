#!/bin/sh
# Builds the two encoders from source into $1: OpenH264 for the picture (BSD) and a cut-down FFmpeg for the sound (LGPL, kept as separate shared libraries).
set -e
OUT=$(mkdir -p "$1" && cd "$1" && pwd); [ -f "$OUT/done" ] && exit 0; W=${DEPS_WORK:-/tmp/qc-deps}; mkdir -p "$W"; cd "$W"
get() { [ -f "$2" ] || curl -fsSL --retry 4 -o "$2" "$1"; echo "$3  $2" | sha256sum -c - >/dev/null || { echo "Wrong checksum: $2"; exit 1; }; }
get https://github.com/cisco/openh264/archive/refs/tags/v2.4.1.tar.gz openh264.tar.gz 8ffbe944e74043d0d3fb53d4a2a14c94de71f58dbea6a06d0dc92369542958ea
get https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n7.1.tar.gz ffmpeg.tar.gz 7ddad2d992bd250a6c56053c26029f7e728bebf0f37f80cf3f8a0e6ec706431a
get https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64 runtime 2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d
mkdir -p oh ff "$OUT/include/wels" "$OUT/lib" "$OUT/licences"; tar xzf openh264.tar.gz -C oh --strip-components=1; tar xzf ffmpeg.tar.gz -C ff --strip-components=1; J=$(nproc)
(cd oh && make -j"$J" ARCH=x86_64 OS=linux BUILDTYPE=Release libopenh264.a >/dev/null 2>&1 && cp libopenh264.a "$OUT/lib" && cp codec/api/wels/*.h "$OUT/include/wels" && cp LICENSE "$OUT/licences/OpenH264.txt")
(cd ff && ./configure --prefix="$OUT" --disable-everything --disable-programs --disable-doc --disable-avformat --disable-avdevice --disable-avfilter --disable-swscale --disable-swresample --disable-postproc --disable-network --disable-autodetect --disable-static --enable-shared --enable-encoder=aac --enable-decoder=aac --build-suffix=-qc | grep -q '^License: LGPL' && make -j"$J" >/dev/null 2>&1 && make install >/dev/null 2>&1 && cp COPYING.LGPLv2.1 "$OUT/licences/FFmpeg-LGPL-2.1.txt")
cp runtime "$OUT/runtime"; cp ffmpeg.tar.gz "$OUT/licences/ffmpeg-7.1-source.tar.gz"; touch "$OUT/done"
