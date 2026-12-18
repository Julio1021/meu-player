#!/bin/bash
# Abre o player com um curso de exemplo e testa o segurar do botão "voltar ao topo".
set -x
P=com.meuapp.player
OUT=prints
mkdir -p $OUT
adb install -r -g app/build/outputs/apk/debug/*.apk
adb root; sleep 4; adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell settings put system accelerometer_rotation 0
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put secure anr_show_background 0
adb shell settings put system user_rotation 0
adb logcat -c

foto() { adb exec-out screencap -p > "$OUT/$1.png"; }
xml() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/$1.xml" >/dev/null 2>&1; }
centro() { local r i; for i in 1 2 3 4 5; do r=$(centro1 "$1"); [ -n "$r" ] && { echo "$r"; return; }; sleep 2; done; }
centro1() {  # centro TEXTO
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  python3 - "$1" <<'PY'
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
}

adb shell am force-stop $P
adb shell "run-as $P sh -c 'mkdir -p files/cursos/ec-999/itens2 shared_prefs'"
adb shell "run-as $P sh -c 'cat > files/cursos/ec-999/indice.json'" < .github/prints/saida-player/indice.json
adb shell "run-as $P sh -c 'cat > files/cursos/ec-999/itens2/501.json'" < .github/prints/saida-player/itens2/501.json
printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><int name=\"tema\" value=\"24\" /><boolean name=\"dica_alca\" value=\"true\" /><boolean name=\"repaginada_vista\" value=\"true\" /><boolean name=\"repaginada_aviso\" value=\"true\" /><boolean name=\"barra_baixo\" value=\"true\" /></map>" \
  | adb shell "run-as $P sh -c 'cat > shared_prefs/ui.xml'"

# fecha um eventual aviso de "isn't responding" do emulador
semAnr() { local w; w=$(centro1 "Wait"); [ -n "$w" ] && adb shell input tap $w; true; }
sleep 20; semAnr
adb shell am start -W -n $P/.CapituloActivity --es slug ec-999 --es capitulo 501; sleep 8; semAnr; sleep 1; foto p01_capitulo
B=$(centro "Parte 01 - Princ"); echo "parte 01: $B"; [ -n "$B" ] && adb shell input tap $B
sleep 8; semAnr; sleep 1; foto p02_player
# rola a lista até o botão de topo aparecer
semAnr
adb shell input swipe 540 2000 540 900 300; sleep 1
adb shell input swipe 540 2000 540 900 300; sleep 3; foto p03_lista_rolada; xml p03
T=$(centro "Voltar ao topo"); echo "botao topo: $T"
if [ -n "$T" ]; then
  set -- $T; X=$1; Y=$2
  # 1) segurar 1,6 s e soltar: o anel aparece e volta; nada acontece
  adb shell input swipe $X $Y $X $Y 1600 & sleep 1.2; foto p04_segurando_1s; wait
  sleep 1.5; foto p05_soltou_cedo; xml p05
  # 2) segurar 3,6 s: o anel completa e trava
  adb shell input swipe $X $Y $X $Y 3600 & sleep 2.4; foto p06_segurando_2s; wait
  sleep 0.3; foto p07_travada; xml p07
  # toque na lista com a trava: ignorado (só mostra o cadeado)
  sleep 3; adb shell input tap 300 1500; sleep 0.8; foto p08_toque_travada; xml p08
  # girar o celular com a trava: continua em pé e travada
  adb shell settings put system user_rotation 1; sleep 3; adb shell input tap 300 1500; sleep 0.8; foto p09_girou_travada; xml p09
  adb shell settings put system user_rotation 0; sleep 3
  # destravar
  # o cadeado fica no meio da tela em pé e some em 2,5 s: tocar e logo tocar nele
  adb shell input tap 300 1700; sleep 0.6; foto p09b_cadeado_meio
  adb shell input tap 300 1700; sleep 0.4; adb shell input tap 540 1200
  sleep 3; foto p10_destravada; xml p10
  # 3) toque rápido: sobe ao topo
  adb shell input swipe 540 2000 540 900 300; sleep 1; adb shell input swipe 540 2000 540 900 300; sleep 2
  T=$(centro "Voltar ao topo"); [ -n "$T" ] && adb shell input tap $T
  sleep 2; foto p11_toque_topo
fi
# 4) a trava da tela cheia continua como antes
orient() { echo "ORIENT $1: $(adb shell dumpsys activity activities | grep -m3 -io 'requestedOrientation=[^ ]*\|mOrientation=[^ ]*' | tr '\n' ' ') $(adb shell dumpsys window displays | grep -m1 -o 'mRotation=[^ ]*\|cur=[^ ]*')"; }
orient depois_destravar
adb shell wm user-rotation lock 1; adb shell settings put system user_rotation 1; sleep 4; orient girou
foto p11b_girou
if adb shell dumpsys window displays | grep -q 'mRotation=0\|mRotation=ROTATION_0'; then
  echo "não girou pelo sistema: usando o botão de tela cheia"
  adb shell input tap 540 400; sleep 0.6; adb shell input tap 1012 655; sleep 4; orient tela_cheia
fi
G=$(centro1 "Got it"); [ -n "$G" ] && { adb shell input tap $G; sleep 1; }
# o botão do cadeado fica no alto, perto do Concluir
adb shell input tap 1200 500; sleep 0.5; adb shell input tap 1892 67
sleep 1.5; foto p12_paisagem_travada; xml p12
# destravar deitado: tocar e logo tocar no cadeado embaixo
adb shell input tap 600 500; sleep 0.6; foto p12b_cadeado_deitado
adb shell input tap 600 500; sleep 0.4; adb shell input tap 1200 940
sleep 2; foto p13_paisagem_destravada; xml p13
adb shell wm user-rotation lock 0; adb shell settings put system user_rotation 0
adb logcat -d > $OUT/logcat.txt
grep -n -A30 "FATAL EXCEPTION" $OUT/logcat.txt | head -80 || true
ls -la $OUT
