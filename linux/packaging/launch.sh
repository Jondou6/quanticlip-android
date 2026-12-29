#!/bin/sh
# Starts QuantiClip from the AppImage or the snap, with the parts it brings along.
H=${SNAP:-$(dirname "$(readlink -f "$0")")}; L="$H/usr/lib"
export GSETTINGS_SCHEMA_DIR="$H/usr/share/glib-2.0/schemas" GDK_PIXBUF_MODULE_FILE="$L/pixbuf.cache" GTK_IM_MODULE_FILE="$L/immodules.cache" GIO_MODULE_DIR="$L/gio" GTK_USE_PORTAL=1; unset GTK_MODULES GTK_PATH GTK_EXE_PREFIX
if [ -n "$SNAP" ]; then
    R="/run/user/$(id -u)"; mkdir -p "$XDG_RUNTIME_DIR" 2>/dev/null; W=${WAYLAND_DISPLAY:-wayland-0}; case "$W" in /*) ;; *) [ -S "$R/$W" ] && export WAYLAND_DISPLAY="$R/$W" ;; esac
    [ -S "$R/pulse/native" ] && export PULSE_SERVER="unix:$R/pulse/native"
    export XDG_CONFIG_HOME="$SNAP_USER_DATA/.config" XDG_DATA_HOME="$SNAP_USER_DATA/.local/share" # its own folders, even where the system names others
    export FONTCONFIG_PATH="$H/etc/fonts" XDG_CACHE_HOME="$SNAP_USER_COMMON/.cache" XDG_DATA_DIRS="$H/usr/share:${XDG_DATA_DIRS:-/usr/local/share:/usr/share}" XKB_CONFIG_ROOT="$H/usr/share/X11/xkb" XLOCALEDIR="$H/usr/share/X11/locale" XCURSOR_PATH="$H/usr/share/icons" PIPEWIRE_MODULE_DIR="$L/pipewire-0.3" SPA_PLUGIN_DIR="$L/spa-0.2" PIPEWIRE_CONFIG_DIR="$H/usr/share/pipewire"
fi
exec "$H/usr/bin/quanticlip" "$@"
