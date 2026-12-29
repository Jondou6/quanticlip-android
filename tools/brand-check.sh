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
if grep -rIh -i 'quanticast' app/src/main/res 2>/dev/null | grep -v -i 'com.quantisheet.quanticast' | grep -q .; then bad app/src/main/res "The old name Quanticast appears in the app's resources."; fi
if [ -d store ]; then
  grep -rIh -i 'quanticast' store 2>/dev/null | grep -v -i 'com.quantisheet.quanticast' | grep -q . && bad store "The old name Quanticast appears in the store listing."
fi
# Store pictures must keep the sizes the stores ask for.
if [ -d store/amazon ]; then
  python3 - <<'P' || bad store/amazon "An Amazon store picture has the wrong size or has transparency where Amazon forbids it."
import glob, sys
from PIL import Image
want = {"icon-114.png": (114, 114), "icon-512.png": (512, 512), "promo-1024x500.png": (1024, 500),
        "firetv-icon-1280x720.png": (1280, 720), "firetv-background-1920x1080.png": (1920, 1080)}
ok = True
for f, size in want.items():
    i = Image.open("store/amazon/" + f)
    if i.size != size: print(f, i.size); ok = False
    if f.startswith("firetv") and i.mode != "RGB": print(f, i.mode); ok = False
for f in glob.glob("store/amazon/firetv/*.png"):
    i = Image.open(f)
    if i.size != (1920, 1080) or i.mode != "RGB": print(f, i.size, i.mode); ok = False
sys.exit(0 if ok else 1)
P
fi
[ $fail = 0 ] && echo "Branding looks right."
exit $fail
