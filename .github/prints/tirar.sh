#!/bin/bash
set -x
P=com.meuapp.player; mkdir -p prints
python3 .github/prints/mock.py & 
adb root; sleep 4; adb wait-for-device
adb shell wm size 720x1520; adb shell wm density 320; adb logcat -G 64M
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

cmd() { adb shell am broadcast -a MEDIR "$@" >/dev/null; }
bytes() { echo "$V $1 $(curl -s localhost:8000/bytes)" >> prints/bytes.txt; }
adb shell settings put secure immersive_mode_confirmations confirmed
for V in novo velho; do
adb install -r -d -g /tmp/$V.apk >> prints/instalou.txt 2>&1
adb logcat -c; prefs 28; adb shell am force-stop $P
tocar; cmd --es marca inicio; sleep 10
for k in 1 2; do
cmd --ei ir 0 --ef vel 1.0 --es marca normal1x-$k; sleep 23
cmd --ef vel 2.0 --es marca vel2-$k; sleep 25
cmd --ef vel 3.0 --es marca vel3-$k; sleep 20
done
cmd --ef vel 1.0 --ei ir 60000 --es marca antes; sleep 42; bytes antes-volta; cmd --es marca volta; for t in 1 2 3; do cmd --ei pulo -10000; sleep 2; done; sleep 2; bytes depois-volta
cmd --es url http://10.0.2.2:8000/hls/a.m3u8 --es marca hls; sleep 40; bytes antes-voltahls; cmd --es marca voltahls; for t in 1 2 3; do cmd --ei pulo -10000; sleep 2; done; sleep 2; bytes depois-voltahls
prefs 28; adb shell am force-stop $P; tocar; cmd --es marca fundo; adb shell input keyevent 3; sleep 2; adb shell cmd statusbar expand-settings; foto $V-aberta 4
adb shell dumpsys media_session > prints/sessao-$V.txt; adb shell cmd statusbar collapse; sleep 1
adb logcat -d -s MED:I > prints/med-$V.txt; adb logcat -d | grep -E "FATAL EXC" > prints/crash-$V.txt
done
kill %1; true
