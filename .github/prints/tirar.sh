#!/bin/bash
set -x
P=com.meuapp.player; mkdir -p prints
python3 .github/prints/mock.py & 
adb install -r -g app/build/outputs/apk/debug/*.apk; adb root; sleep 4; adb wait-for-device
adb shell wm size 720x1520; adb shell wm density 320; adb logcat -G 16M; adb logcat -c
foto() { sleep ${2:-1}; adb exec-out screencap -p > prints/$1.png; }
marca() { adb shell log -t SIL "MARCA $1"; }
tocar_texto() {  # toca no primeiro elemento com o texto
  rm -f /tmp/ui.xml; adb shell rm -f /sdcard/ui.xml; adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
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
prefs() { adb shell am force-stop $P; adb shell mkdir -p /data/data/$P/shared_prefs; printf '%s' "<map><int name=\"tema\" value=\"$1\"/><boolean name=\"repaginada_vista\" value=\"true\"/></map>" > /tmp/ui.x; adb push /tmp/ui.x /data/data/$P/shared_prefs/ui.xml; adb shell rm -f /data/data/$P/files/progresso.json
 printf '%s' '<map><string name="cursos">[{"slug":"ec-101","nome":"Direito Administrativo","t":1}]</string><string name="selecionado">ec-101</string></map>' > /tmp/c.x; adb push /tmp/c.x /data/data/$P/shared_prefs/curso.xml
 adb shell "chown -R \$(stat -c %u:%g /data/data/$P) /data/data/$P/shared_prefs"; }

tocar() { adb shell am start -n $P/.PlaylistsActivity; sleep 7; tocar_texto "Aula 01"; sleep 6; tocar_texto "Princípios da lic"; sleep 6; }
cmd() { adb shell am broadcast -a SILTESTE "$@"; }
adb shell settings put secure immersive_mode_confirmations confirmed

prefs 28; tocar; cmd --ei on 1 --ei nivel 1; sleep 20
cmd --ei ir 0; marca normal; sleep 42
cmd --ei video 0 --ei ir 0; marca semvideo; sleep 42; cmd --ei video 1
adb shell am force-stop $P; prefs 28; adb shell "echo 1000 > /data/data/$P/files/buf; chmod 666 /data/data/$P/files/buf"; tocar; cmd --ei on 1; sleep 20
cmd --ei ir 0; marca buf1000; sleep 42
adb logcat -d -s SIL:I > prints/sil.txt; adb logcat -d -s SILQ:I > prints/silq.txt; adb shell nproc > prints/n.txt; adb logcat -d | grep -iE "c2.*(aac|avc)|goog" | head -20 >> prints/n.txt
touch prints/crash.txt; kill %1; true
