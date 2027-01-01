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
for V in velho novo; do
adb install -r -g /tmp/$V.apk >> prints/instalou.txt 2>&1
adb logcat -c; prefs 28; adb shell am force-stop $P
tocar; cmd --es marca inicio; sleep 3
cmd --ei ir 0 --es marca normal1x; sleep 25
cmd --ef vel 2.0 --es marca vel2; sleep 25
cmd --ef vel 3.0 --es marca vel3; sleep 20
cmd --ef vel 1.0 --es marca busca; for t in 30000 150000 60000 200000 100000; do cmd --ei ir $t; sleep 4; done
sleep 6; bytes antes-volta; cmd --es marca volta; for t in 1 2 3; do cmd --ei pulo -10000; sleep 5; done; sleep 3; bytes depois-volta
cmd --es url http://10.0.2.2:8000/hls/a.m3u8 --es marca hls1x; sleep 20
cmd --ef vel 2.0 --es marca hls2x; sleep 15
cmd --ef vel 1.0 --es marca hlsbusca; for t in 150000 60000 200000; do cmd --ei ir $t; sleep 4; done
sleep 4; bytes antes-voltahls; for t in 1 2 3; do cmd --ei pulo -10000; sleep 5; done; bytes depois-voltahls
foto $V-hls 0
cmd --es marca estresse --ei sil 1 --ei estresse 150; sleep 154
cmd --es marca estresse2 --ei sil 0 --ei estresse 100; sleep 104
adb shell input keyevent 4; sleep 2; prefs 28; adb shell am force-stop $P; tocar
cmd --ei sil 1 --ei ir 0 --es marca silencio; sleep 45; cmd --ei sil 0
cmd --ei play 0 --es marca pausado; sleep 3; adb shell input keyevent 85; sleep 4
cmd --ei ir 255000 --es marca fimdaaula; foto $V-aseguir 12; sleep 12
cmd --es marca fundo; adb shell input keyevent 3; sleep 6; cmd --ei ir 20000; sleep 4; adb shell cmd statusbar expand-notifications; foto $V-notif 4; adb shell cmd statusbar collapse; sleep 4
cmd --ei yt 1 --es marca yt; sleep 5; adb shell cmd statusbar expand-notifications; foto $V-yt 3; adb shell cmd statusbar collapse; sleep 1
adb logcat -d -s MED:I > prints/med-$V.txt
adb shell am force-stop $P; for k in 1 2 3 4 5; do adb shell am start -n $P/.PlaylistsActivity; sleep 4; tocar_texto "Aula 01"; sleep 4; tocar_texto "Princípios da lic"; sleep 1; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; done; sleep 14; foto $V-entrasai 0
adb push /tmp/aula_720p_x.mp4 /data/data/$P/files/x.mp4; adb push /tmp/curto.mp4 /data/data/$P/files/c.mp4
printf '%s' "[{\"id\":\"d1\",\"titulo\":\"Aula baixada\",\"status\":\"pronto\",\"progresso\":100,\"uri\":\"file:///data/data/$P/files/x.mp4\",\"tamanho\":1000}]" > /tmp/d.j; adb push /tmp/d.j /data/data/$P/files/downloads.json
adb shell "chown -R \$(stat -c %u:%g /data/data/$P) /data/data/$P/files"; adb shell am force-stop $P
adb shell am start -n $P/.OfflinePlayerActivity --es id d1; sleep 8; adb shell input tap 700 300; foto $V-baixada 1; adb shell input keyevent 4; sleep 2
adb shell am start -n $P/.PlaylistsActivity; sleep 3; adb shell am startservice -n $P/.ConversorService --es entrada /data/data/$P/files/c.mp4 --es saida /data/data/$P/files/s.mp4 --ei largura 1280 --ei altura 720 --ei taxa 1500000 --ei amostragem 48000 --ei canais 2 --ei canaisEntrada 1 --ei amostragemEntrada 44100; sleep 30
adb shell ls -la /data/data/$P/files/ | grep "s.mp4" > prints/conv-$V.txt; adb shell cat /data/data/$P/files/s.mp4.erro >> prints/conv-$V.txt; adb pull /data/data/$P/files/s.mp4 /tmp/s-$V.mp4; ffprobe -v error -show_entries stream=codec_name,width,height,channels,sample_rate:format=duration -of compact /tmp/s-$V.mp4 >> prints/conv-$V.txt 2>&1
adb logcat -d | grep -E "FATAL EXC|ForegroundServiceDidNot|ANR in|AndroidRuntime: (java|android|Caused)" > prints/crash-$V.txt
done
kill %1; true
