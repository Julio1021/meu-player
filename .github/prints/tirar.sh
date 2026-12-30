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
prefs 28; tocar
marca desligado; sleep 20
cmd --ei on 1 --ei nivel 1 --ei ir 0; marca normal1x; sleep 45; foto a1-botao 0
cmd --ei nivel 2; marca forte1x; sleep 20
cmd --ei nivel 0; marca suave1x; sleep 20
cmd --ei nivel 1 --ef vel 2.0 --ei ir 0; marca normal2x; sleep 30
cmd --ei on 0; marca off; sleep 6; cmd --ei on 1; marca on; sleep 10
cmd --ei play 0; sleep 2; cmd --ei play 1; marca retomou; sleep 8
cmd --ei ir 255000; marca fim; sleep 14; foto a2-fim 0
cmd --ei ir 20000 --ef vel 1.0; sleep 8; adb shell input tap 198 716; foto a3-painel 3; sleep 9; foto a4-painel 0; adb shell input keyevent 4; sleep 1
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; foto a5-deitado 0; adb shell input tap 760 360; foto a6-deitado 1; cmd --ei play 0; sleep 1; adb shell input tap 760 100; sleep 1; tocar_texto "1x"; foto a7-deitado 3
adb shell input keyevent 4; adb shell settings put system user_rotation 0; sleep 3
adb logcat -d -s SIL:I > prints/sil.txt
cmd --ei on 0; prefs 29; tocar; adb shell input tap 198 716; foto b1-desligado 3; cmd --ei play 0; sleep 2; tocar_texto "Pular silêncios"; foto b2-ligado 2; tocar_texto "Forte"; foto b3-forte 2
prefs 20; tocar; adb shell input tap 198 716; foto c1-t20 3
adb shell am start -n $P/.AjustesActivity; foto c2-ajustes 4
adb shell cat /data/data/$P/shared_prefs/player.xml > prints/player.xml
adb logcat -d | grep -E "FATAL EXC|UnexpectedDiscont|stalled" | head -40 > prints/crash.txt
kill %1; true
