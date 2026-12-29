# QuantiClip for Linux

A native port of QuantiClip for Windows (2.7.1): Record, Snap, Guide and Library in one small program, written in C++ with GTK 3 and Cairo. Needs a 64-bit Intel or AMD PC with Ubuntu 22.04 or newer, or another distribution of the same age (glibc 2.35). Tried on Ubuntu 22.04 and 24.04 only.

## Install

| File | For | How |
| --- | --- | --- |
| `QuantiClip-…-x86_64.AppImage` | Any distribution, no admin rights | Allow it to run (Properties, "Executable as program"), then double-click |
| `quanticlip_…_amd64.deb` | Ubuntu, Debian, Mint | Double-click, or `sudo apt install ./quanticlip_…_amd64.deb` |
| `quanticlip_…_amd64.snap` | Testing only until it is in the Snap Store | `sudo snap install --dangerous ./quanticlip_…_amd64.snap`, then `sudo snap connect quanticlip:audio-record` for the microphone |

None of them needs the internet to run.

## X11 and Wayland

Most of today's distributions start in Wayland, where a program can't look at the screen by itself. QuantiClip then uses the desktop's own sharing service (xdg-desktop-portal with PipeWire):

| | X11 | Wayland |
| --- | --- | --- |
| What to record | Chosen in QuantiClip | The desktop asks; "Same as last time" skips the question where the desktop allows it |
| Shortcuts in every program | Built in | Add `quanticlip --record`, `--pause`, `--snap`, `--bookmark` as custom shortcuts in the desktop's settings |
| Guide | Each click becomes a step with its name | Press Add step, or run `quanticlip --step` |
| Highlight clicks | Yes | Not yet |

Not in this version: saving to Dropbox or QuantiLink, transcripts, trimming and GIFs, the webcam circle, scrolling screenshots, drawing on the screen, and copying or hiding text found in a picture.

## Recordings

Sound and picture carry the time at which they were really captured, so skipped pictures never move the picture ahead of the sound. The file is written in pieces that reach the disk every two seconds; after a crash or power cut the next start repairs it.

## Build

```
docker build -t quanticlip-linux packaging
docker run --rm -v "$PWD":/src:ro -v "$PWD/dist":/out quanticlip-linux bash /src/packaging/build.sh /out
```

The version is in `VERSION`; also add it to `packaging/com.quantisuite.QuantiClip.metainfo.xml`. `test/smoke.sh <command>` records for five seconds with the real app and checks that picture and sound arrive; with `CODEC=h264` it first takes the offer to download H.264 from Cisco.

| File | What it does |
| --- | --- |
| `src/rec.h`, `encode.h`, `sound.h` | Recording, encoders, sound devices |
| `src/codec.h` | Getting and loading Cisco's H.264 |
| `src/fmp4.h`, `mp4fix.h` | Crash-safe file and its repair (shared with Android and Windows) |
| `src/sync.h`, `level.h` | Sound timing and even voices (shared with Windows) |
| `src/x11.h`, `wayland.h` | The two display systems |
| `src/draw.h`, `win.h` | Drawing and windows |
| `src/app.h`, `settings.h`, `library.h`, `snap.h`, `guide.h`, `namer.h` | The app itself; `namer.h` finds the names of buttons |

## Video format

None of the packages contains an H.264 encoder. Videos are ordinary, crash-safe MP4 files in one of two formats:

| | Built in | From Cisco |
| --- | --- | --- |
| Format | VP9, royalty-free (libvpx) | H.264 (OpenH264 2.4.1) |
| Plays in | Web browsers, VLC and most current players | Nearly everything, including phones and older players |
| Internet | Never | Once, for a download of about 1 MB |

On its first start QuantiClip offers to download Cisco's own binary, straight from Cisco (`ciscobinary.openh264.org`). It is the same for the AppImage, the .deb and the snap (which has the `network` permission only for this): the file goes into the person's own data folder, so no admin rights are needed, and it is used only if its SHA-256 checksum is right. "Not now", no internet or a blocked download all mean the same thing: recording works at once, in VP9.

Why it works this way: Cisco pays the H.264 patent licence only for copies that meet its conditions (`assets/OpenH264-Cisco-licence.txt`). The binary must be downloaded separately to the person's device and not come inside our packages; the person must be able to turn it off and on (Settings, Video); Settings must show "OpenH264 Video Codec provided by Cisco Systems, Inc."; and the full terms must be available (the Licence button and the copyright file). That licence covers personal use and uses that aren't paid for, such as recording your own meetings. Selling H.264 videos may need a licence of one's own.

## Linux inside Windows (WSLg)

WSLg gives programs no picture of the whole screen and has no screen sharing service. Start with `GDK_BACKEND=x11 quanticlip` and record a single window. If the AppImage doesn't start there, because the system doesn't allow FUSE, add `--appimage-extract-and-run` after its name. QuantiClip warns during and after a recording whose picture is black.
