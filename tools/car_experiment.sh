#!/usr/bin/env bash
# Drives the on-car disconnect bisect for dev.ymr.smartrc.debug.
#
# Usage:
#   tools/car_experiment.sh set mode=alternate samp=1000 tamp=1000 hold=3
#   tools/car_experiment.sh log            # follow RcBle/RcDrive output
#   tools/car_experiment.sh link           # last connect/disconnect per car
#
# The app re-reads files/stress.txt every second, so one install bisects:
#   mode=off        normal driving (slew-limited output)
#   mode=alternate  scripted stick alternation, hold ticks per extreme
#   mode=const      hold one extreme (1000+samp, 1000+tamp)
#
# Decision table:
#   const survives, alternate dies fast     -> change rate is the killer
#   alternate with tiny amp still dies      -> firmware chokes on change, not current
#   alternate with tiny amp survives        -> motor current / amplitude driven
set -euo pipefail
SERIAL=${ANDROID_SERIAL:-100.106.255.120:42623}
PKG=dev.ymr.smartrc.debug
DIR=/sdcard/Android/data/$PKG/files

case "${1:-}" in
  set)
    shift
    : > /tmp/stress.txt
    for kv in "$@"; do printf '%s\n' "$kv" >> /tmp/stress.txt; done
    adb -s "$SERIAL" push /tmp/stress.txt "$DIR/stress.txt" >/dev/null
    adb -s "$SERIAL" shell cat "$DIR/stress.txt"
    ;;
  log)
    adb -s "$SERIAL" logcat -v time RcBle:V RcDrive:V BluetoothGatt:V bt_bta_gattc:V bt_btm_sec:V '*:S'
    ;;
  link)
    adb -s "$SERIAL" shell dumpsys bluetooth_manager | grep -E 'CONNECTED|DISCONNECTED' | grep -i '91:61' | head -6
    ;;
  *)
    sed -n '2,25p' "$0"
    ;;
esac
