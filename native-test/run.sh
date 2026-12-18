#!/bin/bash
# Checks the recorder's file writer, crash repair and trimming on a computer, with real H.264 and AAC.
set -euo pipefail
cd "$(dirname "$0")"
ffmpeg -hide_banner -loglevel error -y -f lavfi -i testsrc2=size=720x1280:rate=30 -t 7 -c:v libx264 -bf 0 -g 60 -x264-params aud=1 -pix_fmt yuv420p -an v.h264
ffmpeg -hide_banner -loglevel error -y -f lavfi -i sine=frequency=440:sample_rate=48000 -t 7 -ac 2 -c:a aac -b:a 96k a.aac
g++ -std=c++17 -O1 -Wall -Wno-unused-function -Wno-unused-result -I../app/src/main/cpp test.cpp ../app/src/main/cpp/ccore.cpp -o /tmp/fmp4test
/tmp/fmp4test out
for f in out.mp4 out-cut.mp4 out-trim.mp4; do
  echo "== $f"; ffprobe -v error -show_entries stream=codec_name,duration,nb_frames:format=duration -of compact "$f"
  if ffmpeg -v error -i "$f" -f null - 2>&1 | grep -q .; then echo "decode errors in $f"; exit 1; fi
done
d=$(ffprobe -v error -show_entries format=duration -of csv=p=0 out-cut.mp4); awk -v d="$d" 'BEGIN{ if (d < 3.5) { print "repaired file too short: " d; exit 1 } }'
echo "native checks passed"
