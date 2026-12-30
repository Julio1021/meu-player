#!/bin/bash
set -x
P=com.meuapp.player; mkdir -p prints
python3 .github/prints/mock.py & 
adb install -r -g app/build/outputs/apk/debug/*.apk; adb root; sleep 4; adb wait-for-device
adb shell wm size 720x1520; adb shell wm density 320; adb logcat -G 16M; adb logcat -c
foto() { sleep ${2:-1}; adb exec-out screencap -p > prints/$1.png; }
marca() { adb shell log -t SIL "MARCA $1"; }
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
prefs() { adb shell am force-stop $P; adb shell mkdir -p /data/data/$P/shared_prefs; printf '%s' "<map><int name=\"tema\" value=\"$1\"/><boolean name=\"repaginada_vista\" value=\"true\"/></map>" > /tmp/ui.x; adb push /tmp/ui.x /data/data/$P/shared_prefs/ui.xml
 printf '%s' '<map><string name="cursos">[{"slug":"ec-101","nome":"Direito Administrativo","t":1}]</string><string name="selecionado">ec-101</string></map>' > /tmp/c.x; adb push /tmp/c.x /data/data/$P/shared_prefs/curso.xml
 adb shell "chown -R \$(stat -c %u:%g /data/data/$P) /data/data/$P/shared_prefs"; }
tocar() { adb shell am start -n $P/.PlaylistsActivity; sleep 6; tocar_texto "Aula 01"; sleep 6; foto $1-capitulo 0; tocar_texto "Princípios da lic"; sleep 6; }
prefs 28; tocar a
marca desligado; foto a1-player 22
tocar_texto "Velocidade 1x"; foto a2-painel 2
tocar_texto "Pular silêncios"; marca ligado; foto a3-ligado 25; adb shell input keyevent 4; foto a4-botao 2; sleep 30
tocar_texto "Velocidade 1x"; sleep 2; tocar_texto "2x"; marca 2x; sleep 20
tocar_texto "Forte"; marca forte; foto a5-forte 15
tocar_texto "Pular silêncios"; marca off2; sleep 6; tocar_texto "Pular silêncios"; marca on2; sleep 6
adb shell input keyevent 4; adb shell input keyevent 85; sleep 2; adb shell input keyevent 85; marca pausou; sleep 8
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; foto a6-deitado 5
adb shell input keyevent 4; adb shell settings put system user_rotation 0; sleep 3
adb logcat -d -s SIL:I > prints/sil.txt
prefs 29; tocar b; tocar_texto "Velocidade"; foto b1-claro 2
prefs 20; tocar c; tocar_texto "Velocidade"; foto c1-t20 2
adb shell am start -n $P/.AjustesActivity; foto c2-ajustes 4
adb shell cat /data/data/$P/shared_prefs/player.xml > prints/player.xml
adb logcat -d | grep -E "FATAL|AndroidRuntime|UnexpectedDiscont|stalled" | head -40 > prints/crash.txt
kill %1; true
