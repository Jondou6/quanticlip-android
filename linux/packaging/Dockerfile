# The oldest system the packages run on: building here keeps them working on everything newer.
FROM ubuntu:22.04
RUN apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get install -y -q --no-install-recommends g++ make nasm pkg-config ca-certificates curl libgtk-3-dev libpulse-dev libpipewire-0.3-dev libpipewire-0.3-modules libxfixes-dev libxi-dev libxcomposite-dev libatspi2.0-dev libbz2-dev patchelf file squashfs-tools desktop-file-utils libglib2.0-bin xkb-data adwaita-icon-theme-full python3-pil > /dev/null
