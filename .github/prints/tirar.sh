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

prefs 28; tocar

rod() { adb shell am broadcast -a VELTESTE --es nome $1 --ei antigo $2 --ei lentas $3 --ei sil $4 --ei vigia $5 --ei dur $6; sleep $(($6+3)); }
adb logcat -G 32M
rod silencio-rapidas 0 0 1 0 230
rod silencio-todas 0 1 1 0 230
rod completo 0 1 1 1 150
adb logcat -d -s VEL:I VELEV:D > prints/vel.txt; adb logcat -c
marca desligado; adb shell am broadcast -a SILTESTE --ei on 1 --ei nivel 1 --ei ir 0 --ef vel 1.0; marca normal1x; sleep 45
adb logcat -d -s SIL:I > prints/sil.txt
adb logcat -d | grep -iE "FATAL EXC|depois de trocar a velocidade" > prints/crash.txt
adb shell "grep -rh 'trocar a velocidade' /data/data/$P/ | tail -20" > prints/registro.txt
kill %1; true
