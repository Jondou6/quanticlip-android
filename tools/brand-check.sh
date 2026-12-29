#!/usr/bin/env bash
# Fails if the app's name, icon or TV banner drift from the Quanti family branding:
# the red tile (#E8463E to #B81F1E), the white camera with the red record dot (#D6302A), and the name QuantiClip.
set -u
fail=0
bad() { echo "::error file=$1::$2"; fail=1; }
m=app/src/main/AndroidManifest.xml
grep -q 'android:label="QuantiClip"' "$m" || bad "$m" "The app's name must be QuantiClip."
grep -q 'android:banner="@drawable/tv_banner"' "$m" || bad "$m" "The Android TV banner is missing."
bg=app/src/main/res/drawable/ic_launcher_background.xml
for c in E8463E B81F1E; do grep -qi "$c" "$bg" || bad "$bg" "The icon tile must use the Quanti red gradient (#$c missing)."; done
fg=app/src/main/res/drawable/ic_launcher_foreground.xml
grep -qi 'D6302A' "$fg" || bad "$fg" "The icon's record dot must be Quanti red #D6302A."
[ -f app/src/main/res/drawable/ic_launcher_monochrome.xml ] || bad "$fg" "The themed (monochrome) icon is missing."
b=app/src/main/res/drawable-xhdpi/tv_banner.png
if [ -f "$b" ]; then
  python3 - "$b" <<'P' || bad "$b" "The TV banner must be 320x180."
import struct, sys
d = open(sys.argv[1], 'rb').read()
w, h = struct.unpack('>II', d[16:24])
sys.exit(0 if (w, h) == (320, 180) else 1)
P
else bad "$b" "The TV banner is missing."; fi
# Old names must not reach people: Quanticast was the working name.
if grep -rIl -i 'quanticast' app/src/main/res >/dev/null 2>&1; then bad app/src/main/res "The old name Quanticast appears in the app's resources."; fi
if [ -d store ]; then
  grep -rIl -i 'quanticast' store >/dev/null 2>&1 && bad store "The old name Quanticast appears in the store listing."
fi
[ $fail = 0 ] && echo "Branding looks right."
exit $fail
