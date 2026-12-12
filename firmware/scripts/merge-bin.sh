#!/bin/bash
# Merges bootloader + partition table + app into one image to flash at 0x0
# (what esptool-js and the README expect). Run after `pio run -e m5stick-c-plus`.
set -euo pipefail
cd "$(dirname "$0")/.."
PIO_HOME="${PLATFORMIO_CORE_DIR:-$HOME/.platformio}"
B=.pio/build/m5stick-c-plus
OUT="${1:-$B/PocketPilot-firmware-M5StickCPlus.bin}"
python3 "$PIO_HOME/packages/tool-esptoolpy/esptool.py" --chip esp32 merge_bin -o "$OUT" \
  --flash_mode dio --flash_freq 40m --flash_size 4MB \
  0x1000 "$B/bootloader.bin" \
  0x8000 "$B/partitions.bin" \
  0xe000 "$PIO_HOME/packages/framework-arduinoespressif32/tools/partitions/boot_app0.bin" \
  0x10000 "$B/firmware.bin"
ls -l "$OUT"
