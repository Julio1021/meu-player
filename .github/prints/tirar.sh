#!/bin/bash
# Instala o APK, põe os dados de exemplo e tira prints de cada tela em cada tema.
set -x
P=com.meuapp.player
OUT=prints
DADOS=.github/prints/saida
TEMAS="${TEMAS:-$(cat .github/prints/temas.txt)}"
mkdir -p $OUT
adb install -r -g app/build/outputs/apk/debug/*.apk
adb root; sleep 4; adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

foto() {  # foto NOME
  sleep "${ESPERA:-4}"
  [ "$(type -t fechar_anr)" = function ] && fechar_anr && sleep 1
  adb exec-out screencap -p > "$OUT/$1.png"
}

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

sleep 25
fechar_anr() { tocar_texto "Wait" >/dev/null 2>&1; tocar_texto "Close app" >/dev/null 2>&1; true; }
fechar_anr
for T in $TEMAS; do
  adb shell am force-stop $P
  adb shell "run-as $P sh -c 'mkdir -p files shared_prefs'"
  adb shell "run-as $P sh -c 'cat > files/youtube.json'" < $DADOS/youtube.json
  adb shell "run-as $P sh -c 'cat > files/progresso.json'" < $DADOS/progresso.json
  adb shell "run-as $P sh -c 'rm -rf files/cursos'"
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><int name=\"tema\" value=\"$T\" /><boolean name=\"dica_alca\" value=\"true\" /><boolean name=\"repaginada_vista\" value=\"true\" /><boolean name=\"repaginada_aviso\" value=\"true\" /><boolean name=\"barra_baixo\" value=\"true\" /></map>" \
    | adb shell "run-as $P sh -c 'cat > shared_prefs/ui.xml'"
  adb shell am start -W -n $P/.PlaylistsActivity; ESPERA=6 foto "t${T}_1_playlists"
  adb shell input swipe 540 1900 540 700 400; foto "t${T}_2_playlists_rolada"
  adb shell input swipe 540 1600 540 900 400; foto "t${T}_3_playlists_capitulos"
  adb shell input swipe 2 1100 400 1100 300; foto "t${T}_3b_menu_lateral"
  adb shell input keyevent 4; sleep 1
  tocar_texto "Atos administrativos" || tocar_texto "atos administrativos"; ESPERA=5 foto "t${T}_4_capitulo"
  tocar_texto "Continuar"; ESPERA=8 foto "t${T}_4b_player"
  tocar_texto "1x"; ESPERA=3 foto "t${T}_4c_velocidade"
  adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
  adb shell am start -W -n $P/.YoutubeActivity; foto "t${T}_5_youtube"
  adb shell am start -W -n $P/.DownloadsActivity; foto "t${T}_6_downloads"
  adb shell am start -W -n $P/.AjustesActivity; foto "t${T}_7_ajustes"
  adb shell input swipe 540 1900 540 600 400; foto "t${T}_8_ajustes_rolada"
  adb shell input swipe 540 1900 540 600 400; sleep 1
  tocar_texto "Tema"; foto "t${T}_9_temas"
  adb shell input keyevent KEYCODE_BACK; sleep 1
  adb shell input keyevent 4; sleep 1
done
# o site (a página do Estratégia) só uma vez
adb shell am start -W -n $P/.MainActivity; ESPERA=12 foto "site"
ls -la $OUT
