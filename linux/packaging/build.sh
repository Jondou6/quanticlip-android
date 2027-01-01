#!/bin/bash
# Builds QuantiClip and its three packages into $1 (run inside the image from packaging/Dockerfile; see README.md).
set -euo pipefail
R=$(cd "$(dirname "$0")/.." && pwd); mkdir -p "$1"; OUT=$(cd "$1" && pwd); D=${DEPS:-$OUT/deps}; V=$(cat "$R/VERSION"); ID=com.quantisuite.QuantiClip; P=$R/packaging; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; export SOURCE_DATE_EPOCH=${SOURCE_DATE_EPOCH:-1798560000}
sh "$P/deps.sh" "$D"; PK="gtk+-3.0 libpulse x11 xext xi xfixes xcomposite libpipewire-0.3 atspi-2 fontconfig"
g++ -std=c++20 -O2 -mssse3 -Wall -Wextra -Wno-unused-function -Wno-unused-parameter -Wno-missing-field-initializers -Wno-misleading-indentation -Wno-deprecated-declarations -Wno-cast-function-type -fstack-protector-strong -D_FORTIFY_SOURCE=2 -DVERSION="\"$V\"" -I"$D/include" $(pkg-config --cflags $PK) "$R/src/main.cpp" -o "$T/quanticlip" -L"$D/lib" -lvpx -l:libbz2.a -lavcodec-qc -lavutil-qc $(pkg-config --libs $PK) -ldl -lpthread -static-libstdc++ -static-libgcc -Wl,--as-needed,-z,relro,-z,now -s
python3 "$P/icons.py" "$T/hicolor"; desktop-file-validate "$P/$ID.desktop"
common() { # $1: a "usr" folder
    install -Dm644 -t "$1/share/quanticlip" "$R"/assets/Inter-*.ttf "$R/assets/OpenH264-Cisco-licence.txt"; install -Dm644 -t "$1/share/applications" "$P/$ID.desktop"; install -Dm644 -t "$1/share/metainfo" "$P/$ID.metainfo.xml"; mkdir -p "$1/share/icons"; cp -r "$T/hicolor" "$1/share/icons/"
}
codecs() { mkdir -p "$1"; for l in libavcodec-qc.so.61 libavutil-qc.so.59; do cp -L "$D/lib/$l" "$1/"; strip --strip-unneeded "$1/$l"; patchelf --set-rpath '$ORIGIN' "$1/$l"; chmod 644 "$1/$l"; done; }

# ---- .deb: uses the system's own GTK, PulseAudio and PipeWire libraries
B=$T/deb; common "$B/usr"; codecs "$B/usr/lib/quanticlip"; install -m755 "$T/quanticlip" "$B/usr/lib/quanticlip/"; patchelf --set-rpath '$ORIGIN' "$B/usr/lib/quanticlip/quanticlip"; mkdir -p "$B/usr/bin" "$B/DEBIAN"; ln -s ../lib/quanticlip/quanticlip "$B/usr/bin/quanticlip"
DOC=$B/usr/share/doc/quanticlip; mkdir -p "$DOC"; cat "$P/copyright" > "$DOC/copyright"; for f in "$R/assets/Inter-LICENSE.txt" "$D/licences/libvpx.txt" "$R/assets/OpenH264-Cisco-licence.txt" "$D/licences/FFmpeg-LGPL-2.1.txt"; do { printf '\n\n==== %s ====\n\n' "$(basename "$f" .txt)"; cat "$f"; } >> "$DOC/copyright"; done; printf 'quanticlip (%s) unstable; urgency=medium\n\n  * First version for Linux.\n\n -- QuantiSuite <support@quantisheet.com>  %s\n' "$V" "$(date -u -R -d @$SOURCE_DATE_EPOCH)" | gzip -9n > "$DOC/changelog.gz"
sed "s/@VERSION@/$V/;s/@SIZE@/$(du -sk "$B/usr" | cut -f1)/" "$P/deb/control" > "$B/DEBIAN/control"; chmod -R u=rwX,go=rX "$B"; (cd "$B" && find usr -type f -print0 | sort -z | xargs -0 md5sum > DEBIAN/md5sums); dpkg-deb --root-owner-group -Zxz --build "$B" "$OUT/quanticlip_${V}_amd64.deb" >/dev/null

# ---- the self-contained folder shared by the AppImage and the snap
A=$T/app; common "$A/usr"; codecs "$A/usr/lib"; install -Dm755 "$T/quanticlip" "$A/usr/bin/quanticlip"; install -m755 "$P/launch.sh" "$A/launch.sh"; X=/usr/lib/x86_64-linux-gnu
never='^(ld-linux.*|libc|libm|libdl|librt|libpthread|libresolv|libutil|libnsl|libanl|libstdc\+\+|libgcc_s)\.so' # always the system's own
desk='^(libX11|libX11-xcb|libxcb|libfontconfig|libfreetype|libharfbuzz|libfribidi|libexpat|libz|libGL|libEGL|libGLX|libGLdispatch|libOpenGL|libdrm|libgbm|libcom_err|libgpg-error|libuuid)\.so' # on every desktop, and tied to its drivers and fonts
bring() { # $1: folder, $2: names to leave out, then the files whose libraries are needed
    local to=$1 skip=$2 n f; shift 2; ldd "$@" 2>/dev/null | awk '$2=="=>" && $3 ~ /^\//{print $3}' | sort -u | while read -r f; do n=$(basename "$f"); if [[ $n =~ $never ]] || [[ -n $skip && $n =~ $skip ]] || [ -e "$to/$n" ]; then continue; fi; cp -L "$f" "$to/$n"; chmod 644 "$to/$n"; patchelf --set-rpath '$ORIGIN' "$to/$n"; done
}
bring "$A/usr/lib" "$desk" "$T/quanticlip"; patchelf --set-rpath '$ORIGIN/../lib' "$A/usr/bin/quanticlip"
mkdir -p "$A/usr/share/glib-2.0/schemas" "$A/usr/lib/gio"; cp /usr/share/glib-2.0/schemas/org.gtk.Settings.*.xml "$A/usr/share/glib-2.0/schemas/"; glib-compile-schemas "$A/usr/share/glib-2.0/schemas"; echo '# none' | tee "$A/usr/lib/pixbuf.cache" > "$A/usr/lib/immodules.cache"
licences() { mkdir -p "$1/usr/share/doc/quanticlip/libraries"; cp "$DOC/copyright" "$1/usr/share/doc/quanticlip/"; for f in "$1"/usr/lib/*.so*; do n=$(basename "$f"); q=$(dpkg -S "*/$n" 2>/dev/null | head -1 | cut -d: -f1) || true; if [ -n "$q" ] && [ -f "/usr/share/doc/$q/copyright" ]; then cp -L "/usr/share/doc/$q/copyright" "$1/usr/share/doc/quanticlip/libraries/$q.txt"; fi; done; }

# ---- AppImage: one file that runs without installing
I=$T/AppDir; cp -r "$A" "$I"; mv "$I/launch.sh" "$I/AppRun"; cp "$P/$ID.desktop" "$I/"; echo "X-AppImage-Version=$V" >/dev/null; cp "$T/hicolor/256x256/apps/$ID.png" "$I/"; ln -s "$ID.png" "$I/.DirIcon"; licences "$I"
mksquashfs "$I" "$T/fs" -root-owned -noappend -no-xattrs -comp zstd -Xcompression-level 19 -b 256K -quiet -no-progress >/dev/null; cat "$D/runtime" "$T/fs" > "$OUT/QuantiClip-$V-x86_64.AppImage"; chmod 755 "$OUT/QuantiClip-$V-x86_64.AppImage"

# ---- snap: sealed off from the system, so it brings everything
S=$T/snap; cp -r "$A" "$S"; bring "$S/usr/lib" "" "$T/quanticlip"; mkdir -p "$S/usr/share/X11" "$S/usr/share/icons/Adwaita/cursors" "$S/usr/share/icons/default" "$S/etc" "$S/meta/gui" "$S/usr/lib/spa-0.2" "$S/usr/lib/pipewire-0.3" "$S/usr/share/pipewire"
PW=$(dirname "$(find /usr/lib -name libpipewire-module-client-node.so | head -1)"); cp "$X"/libpipewire-0.3.so.0 "$S/usr/lib/"; for m in protocol-native client-node client-device adapter metadata session-manager rt rtkit; do if [ -f "$PW/libpipewire-module-$m.so" ]; then cp "$PW/libpipewire-module-$m.so" "$S/usr/lib/pipewire-0.3/"; fi; done; for m in support videoconvert; do cp -r "$X/spa-0.2/$m" "$S/usr/lib/spa-0.2/"; done
printf 'context.properties = { log.level = 0 }\ncontext.spa-libs = { support.* = support/libspa-support\n video.convert.* = videoconvert/libspa-videoconvert }\ncontext.modules = [ { name = libpipewire-module-protocol-native } { name = libpipewire-module-client-node } { name = libpipewire-module-client-device } { name = libpipewire-module-adapter } { name = libpipewire-module-metadata } { name = libpipewire-module-session-manager } ]\n' > "$S/usr/share/pipewire/client.conf"
bring "$S/usr/lib" "" "$S"/usr/lib/pipewire-0.3/*.so "$S"/usr/lib/spa-0.2/*/*.so "$S/usr/lib/libpipewire-0.3.so.0"; find "$S/usr/lib/pipewire-0.3" -name '*.so' -exec patchelf --set-rpath '$ORIGIN/..' {} +; find "$S/usr/lib/spa-0.2" -name '*.so' -exec patchelf --set-rpath '$ORIGIN/../..' {} +; patchelf --set-rpath '$ORIGIN' "$S/usr/lib/libpipewire-0.3.so.0"
cp -rL /etc/fonts "$S/etc/"; cp -rL /usr/share/X11/xkb /usr/share/X11/locale "$S/usr/share/X11/"; for c in default left_ptr text xterm pointer hand2 crosshair cross move fleur grab grabbing nw-resize ne-resize nwse-resize nesw-resize top_left_corner bottom_right_corner; do if [ -e "/usr/share/icons/Adwaita/cursors/$c" ]; then cp -L "/usr/share/icons/Adwaita/cursors/$c" "$S/usr/share/icons/Adwaita/cursors/"; fi; done; printf '[Icon Theme]\nInherits=Adwaita\n' > "$S/usr/share/icons/default/index.theme"
sed "s/@VERSION@/$V/" "$P/snap/snap.yaml" > "$S/meta/snap.yaml"; sed "s#^Icon=.*#Icon=\${SNAP}/meta/gui/icon.png#" "$P/$ID.desktop" > "$S/meta/gui/quanticlip.desktop"; cp "$T/hicolor/512x512/apps/$ID.png" "$S/meta/gui/icon.png"; licences "$S"; chmod -R u=rwX,go=rX "$S"; chmod 755 "$S/launch.sh" "$S/usr/bin/quanticlip"
rm -f "$OUT/quanticlip_${V}_amd64.snap"; mksquashfs "$S" "$OUT/quanticlip_${V}_amd64.snap" -noappend -comp xz -no-xattrs -no-fragments -all-root -quiet -no-progress >/dev/null
ls -la "$OUT"/*.deb "$OUT"/*.AppImage "$OUT"/*.snap
