#!/bin/sh
# Install, launch in the three languages, fail on any crash.
set -e
PKG=com.ipcamerarecovery.pro.debug
mkdir -p shots
adb install app-debug.apk
for lang in en ar tr; do
  adb shell am force-stop $PKG
  adb shell cmd locale set-app-locales $PKG --locales $lang
  adb logcat -c
  adb shell am start -W -n $PKG/com.ipcamerarecovery.pro.MainActivity
  sleep 8
  adb exec-out screencap -p > shots/$lang.png
  if adb logcat -d | grep -q "FATAL EXCEPTION"; then adb logcat -d | grep -A40 "FATAL EXCEPTION"; exit 1; fi
  adb shell pidof $PKG
done
