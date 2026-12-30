#!/bin/bash
set -x
P=com.meuapp.player; mkdir -p prints
python3 .github/prints/mock.py 2> prints/pedidos.txt &
adb install -r -g app/build/outputs/apk/debug/*.apk; adb root; sleep 4; adb wait-for-device
adb shell wm size 720x1520; adb shell wm density 320; adb shell settings put system font_scale 1.0
adb shell dumpsys package com.google.android.webview | grep versionName > prints/webview.txt
adb logcat -c
foto() { sleep ${2:-3}; adb exec-out screencap -p > prints/$1.png; }
tocar_texto() {  # toca no primeiro elemento com o texto
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  local b
  b=$(python3 - "$1" <<'PY'
import re, sys
t = sys.argv[1]
x = open('/tmp/ui.xml', encoding='utf-8').read()
for m in re.finditer(r'<node [^>]*>', x):
    n = m.group(0)
    tx = re.search(r' text="([^"]*)"', n); cd = re.search(r'content-desc="([^"]*)"', n)
    if (tx and t in tx.group(1)) or (cd and t in cd.group(1)):
        a = list(map(int, re.findall(r'\d+', re.search(r'bounds="([^"]*)"', n).group(1))))
        print((a[0] + a[2]) // 2, (a[1] + a[3]) // 2); break
PY
)
  [ -n "$b" ] && adb shell input tap $b
}
abrir() { adb shell am start -n $P/.MainActivity --es acao abrir --es url "$1"; }
pl() { adb shell am start -n $P/.PlaylistsActivity; }
tema() { adb shell am force-stop $P; adb shell "mkdir -p /data/data/$P/shared_prefs; echo '<map><int name=\"tema\" value=\"$1\"/><boolean name=\"repaginada_vista\" value=\"true\"/></map>' > /data/data/$P/shared_prefs/ui.xml; chown -R \$(stat -c %u:%g /data/data/$P) /data/data/$P/shared_prefs"; }

tema 28; abrir http://10.0.2.2:8000/app/dashboard/pacote/300; sleep 30
adb shell am start -f 0x20000 -n $P/.MainActivity --es acao investigar_curso; foto 01-rel 10
for k in 1 2 3; do adb shell uiautomator dump /sdcard/u.xml; adb pull /sdcard/u.xml prints/rel$k.xml; adb shell input swipe 360 1200 360 400 300; sleep 1; done
adb logcat -d | grep -E "FATAL|chromium.*(Uncaught|Error)" > prints/crash.txt
kill %1; true
