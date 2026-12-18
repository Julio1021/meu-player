#!/bin/bash
# Prints da aba Site: página, painel de favoritos/atalhos (com e sem teclado),
# sugestões ao digitar, menu do site e "Localizar na página", em vários temas.
set -x
P=com.meuapp.player
OUT=prints
TEMAS="${TEMAS_SITE:-24 20 2 23}"
mkdir -p $OUT
adb install -r -g app/build/outputs/apk/debug/*.apk
adb root; sleep 4; adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb logcat -c; (adb logcat -v time > $OUT/logcat_vivo.txt 2>&1 &)

foto() { sleep "${ESPERA:-3}"; timeout 20 adb exec-out screencap -p > "$OUT/$1.png"; }

tocar_texto() {
  timeout 25 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  timeout 10 adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  local b
  b=$(python3 - "$1" <<'PY'
import re, sys
t = sys.argv[1]
x = open('/tmp/ui.xml', encoding='utf-8').read()
for m in re.finditer(r'<node [^>]*>', x):
    n = m.group(0)
    tx = re.search(r' text="([^"]*)"', n); cd = re.search(r'content-desc="([^"]*)"', n)
    if (tx and t == tx.group(1)) or (cd and t == cd.group(1)):
        a = list(map(int, re.findall(r'\d+', re.search(r'bounds="([^"]*)"', n).group(1))))
        print((a[0] + a[2]) // 2, (a[1] + a[3]) // 2); break
PY
)
  [ -n "$b" ] && adb shell input tap $b
}

FAV='[{"u":"https://www.estrategiaconcursos.com.br/app/dashboard/cursos/123/aulas","t":"Língua Portuguesa para Concursos - Prof. Fulano"},{"u":"https://cj.estrategia.com/cursos","t":"Meus cursos - Carreiras Jurídicas"}]'
REC='[{"u":"https://m.youtube.com/watch?v=abc","t":"Licitações - GRAN - YouTube"},{"u":"https://www.estrategiaconcursos.com.br/app/dashboard/cursos","t":"Meus Cursos"},{"u":"https://www.google.com/search?q=lei+14133","t":"lei 14133 - Pesquisa Google"},{"u":"https://cj.estrategia.com/","t":"Estratégia Carreiras Jurídicas"}]'
esc() { python3 -c 'import sys,html;print(html.escape(sys.argv[1],quote=True))' "$1"; }

for T in $TEMAS; do
  adb shell am force-stop $P
  adb shell "run-as $P sh -c 'mkdir -p files shared_prefs'"
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><int name=\"tema\" value=\"$T\" /><boolean name=\"dica_alca\" value=\"true\" /><boolean name=\"repaginada_vista\" value=\"true\" /><boolean name=\"repaginada_aviso\" value=\"true\" /><boolean name=\"barra_baixo\" value=\"true\" /></map>" \
    | adb shell "run-as $P sh -c 'cat > shared_prefs/ui.xml'"
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"favoritos\">$(esc "$FAV")</string><string name=\"recentes\">$(esc "$REC")</string></map>" \
    | adb shell "run-as $P sh -c 'cat > shared_prefs/site.xml'"
  adb shell am start -W -n $P/.MainActivity; ESPERA=14 foto "site_t${T}_1_pagina"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/site_t${T}_1_ui.xml" >/dev/null 2>&1
  tocar_texto "Endereço ou pesquisa"; ESPERA=4 foto "site_t${T}_2_painel_teclado"
  adb shell input keyevent 4; foto "site_t${T}_3_painel"
  adb shell input swipe 540 1700 540 900 300; foto "site_t${T}_3b_painel_rolado"
  adb shell input text "estr"; foto "site_t${T}_4_digitando"
  adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
  tocar_texto "Menu do site"; foto "site_t${T}_5_menu"
  adb shell input swipe 540 1800 540 600 300; foto "site_t${T}_6_menu_rolado"
  adb shell input keyevent 4; sleep 1
  tocar_texto "Menu do site"; sleep 2; tocar_texto "Localizar na página"; sleep 2; adb shell input text "a"; foto "site_t${T}_7_localizar"
  adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
done
adb logcat -d -b crash > $OUT/erros.txt 2>&1
adb logcat -d | grep -iE "meuapp|AndroidRuntime|FATAL" | tail -400 > $OUT/logcat.txt 2>&1
ls -la $OUT
