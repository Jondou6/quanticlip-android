#!/bin/bash
# Records for five seconds with the real app ("$@" is the command) and checks the file. Needs a display, PulseAudio and ffmpeg.
set -u; SETTINGS=${SETTINGS:-$HOME/.config/quanticlip/settings.ini}; V=${VIDEOS:-$HOME/Videos}/QuantiClip; find "$V" -name '*.mp4' 2>/dev/null | sort > /tmp/before
pactl load-module module-null-sink sink_name=qc_test >/dev/null; pactl set-default-sink qc_test
ffplay -loglevel quiet -f lavfi -i testsrc2=s=640x480:r=30 -left 40 -top 40 & A=$!; ffmpeg -loglevel quiet -re -f lavfi -i sine=440 -t 90 -f pulse qc_test & B=$!
"$@" > /tmp/app.log 2>&1 & sleep 6
if [ "${CODEC:-vp9}" = h264 ]; then for w in $(xdotool search --onlyvisible --name '^QuantiClip$'); do xdotool windowactivate $w; done 2>/dev/null; sleep .5; xdotool key Return; for i in $(seq 25); do sleep 1; grep -qs '^H264=1' "$SETTINGS" && break; done; grep -s '^H264' "$SETTINGS"; import -window root /tmp/offer.png; fi
"$@" --record; sleep 5; "$@" --record; sleep 3; import -window root /tmp/smoke.png 2>/dev/null; kill $A $B
F=$(find "$V" -name '*.mp4' 2>/dev/null | sort | comm -13 /tmp/before - | head -1); [ -n "$F" ] || { echo "No recording was made"; cat /tmp/app.log; exit 1; }
ffprobe -v error -show_entries stream=codec_name,duration -of csv=p=0 "$F" | tee /tmp/streams; ffmpeg -v error -xerror -i "$F" -f null - || exit 1
L=$(ffmpeg -i "$F" -af volumedetect -vn -f null - 2>&1 | grep -oE 'max_volume: [-0-9.]+' | cut -d' ' -f2); echo "Loudest sound: $L dB"
grep -q "^${CODEC:-vp9}," /tmp/streams || { echo "Not saved as ${CODEC:-vp9}"; grep -a "H.264" /tmp/app.log; exit 1; }
awk -F, '$2 > 3.5 && $2 < 7 {n++} END {exit n != 2}' /tmp/streams && awk "BEGIN {exit !($L > -40)}" && echo "The recording has picture and sound."
