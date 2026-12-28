#!/bin/bash
# Instala o APK, põe os dados de exemplo e tira prints das telas em cada tema.
P=com.meuapp.player
OUT=prints
D=.github/prints/saida
TEMAS="${TEMAS:-$(cat .github/prints/temas.txt)}"
mkdir -p $OUT
# todo comando do adb tem limite de tempo; se o emulador cair, para em vez de ficar esperando
adb() { timeout ${LIMITE:-60} "$(command -v -p adb || echo /usr/local/lib/android/sdk/platform-tools/adb)" "$@"; }
vivo() { adb shell true >/dev/null 2>&1 || { sleep 5; adb shell true >/dev/null 2>&1; } || { echo "EMULADOR CAIU"; ls -la $OUT; exit 1; }; }
adb install -r -g app/build/outputs/apk/debug/*.apk
adb root; sleep 4; adb wait-for-device; vivo
for x in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $x 0; done
adb shell settings put secure show_ime_with_hard_keyboard 0
# relógio parado na barra de status, para comparar as imagens
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter >/dev/null
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0900 >/dev/null
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false >/dev/null
adb logcat -c

centro() {  # centro do elemento com o texto (ou descrição) $1; $2 = qual deles (0 = o primeiro)
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb exec-out cat /sdcard/ui.xml > /tmp/ui.xml 2>/dev/null
  python3 - "$1" "${2:-0}" <<'PY'
import re, sys
t, qual = sys.argv[1], int(sys.argv[2])
x = open('/tmp/ui.xml', encoding='utf-8', errors='replace').read(); achados = []
for m in re.finditer(r'<node [^>]*>', x):
    n = m.group(0)
    tx = re.search(r' text="([^"]*)"', n); cd = re.search(r'content-desc="([^"]*)"', n)
    if (tx and t in tx.group(1)) or (cd and t in cd.group(1)):
        a = list(map(int, re.findall(r'-?\d+', re.search(r'bounds="([^"]*)"', n).group(1))))
        if a[2] > a[0] and a[3] > a[1]: achados.append(((a[0] + a[2]) // 2, (a[1] + a[3]) // 2))
if len(achados) > qual: print(*achados[qual])
PY
}
tocar() { local b; b=$(centro "$1" "${2:-0}"); if [ -n "$b" ]; then adb shell input tap $b; echo "toque em '$1' ($b)"; else echo "NÃO ACHEI '$1'"; return 1; fi; }
segurar() { local b; b=$(centro "$1" "${2:-0}"); [ -n "$b" ] && adb shell input swipe $b $b 900; }
foto() {  # foto NOME (espera ESPERA segundos)
  sleep "${ESPERA:-3}"; vivo; echo "$(date +%T) foto $1"
  # janela "não está respondendo" do emulador lento: esperar
  if adb shell dumpsys window 2>/dev/null | grep -q "Application Not Responding"; then echo "ANR antes de $1"; tocar "Wait"; sleep 3; fi
  for i in 1 2 3; do adb exec-out screencap -p > "$OUT/$1.png"; [ -s "$OUT/$1.png" ] && break; sleep 2; done
}
. .github/prints/pcloud.sh
voltar() { adb shell input keyevent 4; sleep 1; }
abre() { adb shell am start -W -n $P/.$1 "${@:2}" >/dev/null; }
por() { adb shell "run-as $P sh -c 'cat > $2'" < "$1"; }
lista() { adb shell am force-stop $P; abre PlaylistsActivity; sleep ${1:-7}; }   # a lista de playlists, aberta do zero

sleep 20
for T in $TEMAS; do
  vivo
  adb shell am force-stop $P
  adb shell "run-as $P sh -c 'rm -rf files/cursos; mkdir -p files/cursos/pc-100 shared_prefs'"
  por $D/youtube.json files/youtube.json; por $D/progresso.json files/progresso.json; por $D/downloads.json files/downloads.json
  por $D/indice_pc.json files/cursos/pc-100/indice_pc.json; por $D/curso.xml shared_prefs/curso.xml
  for f in $D/resumo2_*.json; do por $f files/cursos/pc-100/$(basename $f); done
  # imagens de exemplo: as miniaturas dos downloads e do YouTube e a cena do vídeo em que parou
  I=.github/prints/img; adb shell "run-as $P sh -c 'mkdir -p files/miniaturas files/cenas cache/yt_mini'"
  for n in 1 2 3; do por $I/d$n.jpg files/miniaturas/d$n.jpg; done
  python3 - $D > /tmp/imagens.txt <<'PY'
import json, sys
y = json.load(open(sys.argv[1] + '/youtube.json'))
for i, l in enumerate(y):
    for v in l['videos'][:1]: print('y%d.jpg' % i, 'cache/yt_mini/%s.jpg' % v['id'])
p = json.load(open(sys.argv[1] + '/progresso.json')); u = p['ultimo_pc-100']['video']
print('capa.jpg', 'files/cenas/%s_%d.jpg' % (u, p['v'][u]['p'] // 60000))
PY
  while read -r a b <&3; do por $I/$a $b; done 3< /tmp/imagens.txt; cat /tmp/imagens.txt
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><int name=\"tema\" value=\"$T\" /><boolean name=\"dica_alca\" value=\"true\" /><boolean name=\"repaginada_vista\" value=\"true\" /><boolean name=\"repaginada_aviso\" value=\"true\" /><boolean name=\"barra_baixo\" value=\"true\" /></map>" > /tmp/ui_prefs.xml
  por /tmp/ui_prefs.xml shared_prefs/ui.xml
  { [ "$EXTRAS" = 1 ] || [ "$EXTRAS" = folhas ]; } && continue
  abre PlaylistsActivity; ESPERA=6 foto "t${T}_01_playlists"
  adb shell input swipe 540 1800 540 700 500; foto "t${T}_02_playlists_rolada"
  adb shell input swipe 540 1700 540 700 500; foto "t${T}_03_playlists_capitulos"
  tocar "Opções de " && ESPERA=2 foto "t${T}_04_folha_capitulo" && voltar
  adb shell input swipe 540 700 540 2000 200; adb shell input swipe 540 700 540 2000 200; sleep 1
  tocar "Curso: " && ESPERA=2 foto "t${T}_05_folha_cursos" && voltar
  tocar "Abrir o menu" && ESPERA=2 foto "t${T}_06_menu_lateral" && voltar
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; foto "t${T}_07_capitulo"
  tocar "Mais opções" && ESPERA=2 foto "t${T}_08_menu_opcoes" && voltar
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f3 >/dev/null; sleep 2
  adb shell input swipe 540 1800 540 700 500; foto "t${T}_09_capitulo_secoes"
  voltar
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; sleep 2
  tocar "Continuar"; ESPERA=9 foto "t${T}_10_player"
  adb shell input tap 292 993; ESPERA=3 foto "t${T}_11_velocidade"
  adb shell input tap 540 2080; sleep 2; voltar
  ESPERA=2 foto "t${T}_12_player_ligado"
  adb shell input swipe 540 2000 540 1100 400; ESPERA=2 foto "t${T}_13_player_lista"
  voltar; sleep 1; voltar
  abre YoutubeActivity; foto "t${T}_14_youtube"
  abre DownloadsActivity; foto "t${T}_15_downloads"
  abre AjustesActivity; foto "t${T}_16_ajustes"
  tocar "Qualidade ao assistir" && ESPERA=2 foto "t${T}_17_dialogo" && voltar
  for i in 1 2 3 4; do adb shell input swipe 540 1900 540 500 300; done; foto "t${T}_18_ajustes_fim"
  for i in 1 2 3 4 5; do adb shell input swipe 540 600 540 2000 200; done; sleep 1
  for i in 1 2 3 4 5 6 7 8; do if tocar "Tema"; then ESPERA=2 foto "t${T}_19_temas"; voltar; break; fi; adb shell input swipe 540 1600 540 1000 400; sleep 1; done
  abre SaudeActivity; foto "t${T}_20_saude"
  # quanto custa desenhar enquanto rola (tempo do processador por quadro) e quanta memória a tela usa
  adb shell am force-stop $P; abre PlaylistsActivity; sleep 7
  adb shell dumpsys gfxinfo $P reset >/dev/null
  for i in 1 2 3 4 5; do adb shell input swipe 540 1800 540 700 250; sleep 0.4; adb shell input swipe 540 700 540 1800 250; sleep 0.4; done
  adb shell dumpsys gfxinfo $P framestats > $OUT/fluidez_$T.txt
  adb shell dumpsys meminfo $P > $OUT/memoria_$T.txt
  adb logcat -d -v time | grep -c "FATAL EXCEPTION" > $OUT/quedas_$T.txt
  # depois disso o player continua abrindo normalmente
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; sleep 2; tocar "Continuar"; ESPERA=7 foto "t${T}_20_player_de_novo"; voltar
done
if [ "$EXTRAS" != 1 ] && [ "$EXTRAS" != folhas ] && { [ "$TEMAS" = 28 ] || [ "$TEMAS" = 29 ]; }; then
  T=$TEMAS
  # janelas, avisos e grupos da lista
  adb shell am force-stop $P
  adb shell "run-as $P sh -c 'mkdir -p files/cursos/vk-555'"; por $D/vk_indice.json files/cursos/vk-555/indice.json; por $D/vk_lista_7.json files/cursos/vk-555/lista_7.json; por $D/vk.xml shared_prefs/vk.xml
  abre PlaylistsActivity; sleep 6; adb shell input swipe 540 1800 540 700 500; sleep 1
  tocar "Opções de " 2 && sleep 1 && tocar "Mover para a posi" && ESPERA=3 foto "t${T}_21_mover" && voltar
  tocar "Opções de " 2 && sleep 1 && tocar "Organizar a ordem" && ESPERA=2 foto "t${T}_22_organizar" && voltar
  tocar "Opções de " 2 && sleep 1 && tocar "Fixar no topo" && ESPERA=1 foto "t${T}_23_aviso"
  sleep 3; tocar "Opções de " 3 && sleep 1 && tocar "Ocultar desta lista" && sleep 4
  foto "t${T}_24_grupos"
  for i in 1 2 3; do adb shell input swipe 540 1800 540 500 300; done; foto "t${T}_25_ocultas"
  abre YoutubeActivity; sleep 2; tocar "Adicionar" && ESPERA=3 foto "t${T}_28_adicionar" && voltar
  abre DownloadsActivity; sleep 2; tocar "Opções" 0 && ESPERA=2 foto "t${T}_29_downloads_opcoes" && tocar "Renomear" && ESPERA=3 foto "t${T}_29_renomear" && voltar; voltar
  # dedo parado num cartão e num botão: eles afundam
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; ESPERA=3 foto "t${T}_26_solto"
  b=$(centro "Baixar o cap"); y=${b#* }; adb shell input swipe 800 $y 800 $y 5000 & sleep 1.2; ESPERA=0 foto "t${T}_26_dedo_cartao"; wait; sleep 1; voltar; sleep 1
  b=$(centro "Continuar"); y=${b#* }; adb shell input swipe 800 $y 800 $y 5000 & sleep 1.2; ESPERA=0 foto "t${T}_27_dedo_botao"; wait; sleep 3; voltar; sleep 1
  # VK: menu do vídeo e janela de renomear
  adb shell am start -W -n $P/.CapituloActivity --es slug vk-555 --es capitulo 7 >/dev/null; ESPERA=4 foto "t${T}_33_vk"
  adb shell input swipe 540 1700 540 900 400; sleep 1; segurar "Regime jur" && ESPERA=2 foto "t${T}_34_vk_menu" && tocar "Renomear" && ESPERA=3 foto "t${T}_35_vk_renomear" && voltar; voltar; voltar
  # a luz acompanha o celular: liga a opção e inclina o aparelho
  abre AjustesActivity; sleep 2; for i in 1 2 3; do adb shell input swipe 540 1900 540 500 300; done; sleep 1
  luz() { local b; for i in 1 2 3 4 5; do b=$(centro "A luz acompanha"); if [ -n "$b" ]; then adb shell input tap 985 $((${b#* } + 45)); echo "chave da luz ($b)"; return; fi; adb shell input swipe 540 1000 540 1500 400; sleep 1; done; }
  luz
  sleep 1; foto "t${T}_39_luz_ligada"; abre PlaylistsActivity; adb emu sensor set acceleration 0:9.8:0; sleep 6; ESPERA=0 foto "t${T}_40_luz_reta"
  adb emu sensor set acceleration 6:7.7:0; ESPERA=1 foto "t${T}_40_luz_inclinada"; adb emu sensor set acceleration 0:9.8:0
  abre AjustesActivity; sleep 1; luz; voltar
  # letra grande
  adb shell settings put system font_scale 1.3; sleep 2; adb shell am force-stop $P
  abre PlaylistsActivity; ESPERA=6 foto "t${T}_36_letra_grande"; adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; ESPERA=4 foto "t${T}_37_letra_grande_capitulo"
  abre AjustesActivity; ESPERA=3 foto "t${T}_38_letra_grande_ajustes"; adb shell settings put system font_scale 1.0; sleep 2; adb shell am force-stop $P
  # deitado
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3
  abre PlaylistsActivity; ESPERA=7 foto "t${T}_31_deitado"
  adb shell settings put system user_rotation 0; sleep 3
  # celular pequeno, com gestos em vez dos três botões (como o dele)
  adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
  adb shell wm size 720x1520; adb shell wm density 320; sleep 3; adb shell am force-stop $P
  abre PlaylistsActivity; ESPERA=6 foto "t${T}_41_pequeno"; tocar "Abrir o menu" && ESPERA=2 foto "t${T}_42_pequeno_menu" && voltar
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; sleep 3; adb shell input swipe 360 500 360 1300 300; ESPERA=2 foto "t${T}_43_pequeno_capitulo"
  tocar "Continuar"; ESPERA=8 foto "t${T}_44_pequeno_player"; adb shell input tap 198 580; ESPERA=3 foto "t${T}_53_pequeno_velocidade"; voltar; voltar; sleep 1
  abre AjustesActivity; ESPERA=3 foto "t${T}_45_pequeno_ajustes"; abre DownloadsActivity; ESPERA=3 foto "t${T}_46_pequeno_downloads"
  abre YoutubeActivity; ESPERA=3 foto "t${T}_47_pequeno_youtube"
  lista; adb shell input swipe 360 1100 360 420 500; ESPERA=2 foto "t${T}_48_pequeno_rolada"; adb shell input swipe 360 1100 360 420 500; ESPERA=2 foto "t${T}_49_pequeno_capitulos"
  adb shell input swipe 360 700 360 780 300; ESPERA=2 foto "t${T}_50_pequeno_barra"
  tocar "Opções de " && ESPERA=2 foto "t${T}_51_pequeno_folha" && voltar
  abre AjustesActivity; sleep 2; tocar "Qualidade ao assistir" && ESPERA=2 foto "t${T}_52_pequeno_dialogo" && voltar
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; sleep 3; adb shell input swipe 360 1100 360 500 400; ESPERA=2 foto "t${T}_54_pequeno_capitulo_rolado"
  lista; adb shell input swipe 360 1100 360 400 500; adb shell input swipe 360 1100 360 400 500; sleep 1; tocar "Opções de " 1 && sleep 1 && tocar "Organizar a ordem" && ESPERA=2 foto "t${T}_55_pequeno_organizar" && voltar
  tocar "Opções de " 1 && sleep 1 && tocar "ixar no topo" && ESPERA=1 foto "t${T}_56_pequeno_aviso"; sleep 3
  adb shell am start -W -n $P/.CapituloActivity --es slug vk-555 --es capitulo 7 >/dev/null; sleep 3; adb shell input swipe 360 1100 360 600 400; sleep 1; segurar "Regime jur" && sleep 1 && tocar "Renomear" && ESPERA=3 foto "t${T}_57_pequeno_renomear" && voltar; voltar; voltar
  adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton
  adb shell wm size reset; adb shell wm density reset; sleep 3
  # com as animações ligadas: filme curto (entrada, folha, janela, troca de tela)
  for x in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $x 1; done
  adb shell am force-stop $P; sleep 1
  LIMITE=120 adb shell screenrecord --size 540x1200 --bit-rate 8000000 --time-limit 90 /sdcard/mov.mp4 & sleep 1
  abre PlaylistsActivity; sleep 6
  adb shell input swipe 540 1800 540 900 900; sleep 1
  tocar "Opções de " 0 && sleep 2; voltar; sleep 2
  tocar "Primeiro Reinado"; sleep 4; voltar; sleep 3
  adb shell input swipe 540 900 540 1300 200; sleep 1; adb shell input tap 336 2130; sleep 3; adb shell input tap 743 2130; sleep 3; adb shell input tap 946 2130; sleep 3
  tocar "Qualidade ao assistir" && sleep 2; voltar; sleep 1; tocar "Abrir o menu"; sleep 2; voltar; sleep 1; adb shell input tap 132 2130; sleep 3
  wait; adb pull /sdcard/mov.mp4 $OUT/mov.mp4
  for x in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $x 0; done
  adb shell am force-stop $P
  abre MainActivity; ESPERA=14 foto "site"; tocar "Menu do site" && ESPERA=2 foto "site_menu" && voltar
  tocar "Endereço ou pesquisa" && ESPERA=3 foto "site_painel" && voltar; adb shell am force-stop $P
fi
if [ "$EXTRAS" = folhas ]; then
  # folhas e janelas compridas, roladas
  T=$TEMAS; adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural; adb shell wm size 720x1520; adb shell wm density 320; sleep 3; adb shell am force-stop $P
  abre AjustesActivity; sleep 4; for i in 1 2 3 4 5 6 7 8 9; do adb shell input swipe 360 1100 360 300 250; sleep 0.4; done; sleep 2; tocar "Diagn"; sleep 3
  adb shell input swipe 360 1300 360 500 400; sleep 1; adb shell input swipe 360 1300 360 1000 400; ESPERA=2 foto "t${T}_74_diagnostico_rolado"; adb shell input swipe 360 500 360 900 300; sleep 1
  tocar "completo" ; ESPERA=7 foto "t${T}_74_relatorio"; adb shell input swipe 360 1000 360 500 400; ESPERA=2 foto "t${T}_74_relatorio_rolado"; voltar; voltar; sleep 1
  lista; adb shell input swipe 360 1100 360 420 500; adb shell input swipe 360 1100 360 420 500; sleep 1; tocar "Opções de " 1; sleep 2; tocar "Organizar a ordem"; ESPERA=3 foto "t${T}_55_organizar"; for i in 1 2 3; do adb shell input swipe 200 1000 200 500 300; done; ESPERA=2 foto "t${T}_55_organizar_fim"; voltar; voltar
  abre MainActivity; sleep 12; tocar "Menu do site"; sleep 2; adb shell input swipe 360 1300 360 700 400; sleep 1; adb shell input swipe 360 1300 360 1000 400; ESPERA=2 foto "t${T}_98_menu_site"; voltar; voltar
  # janela com três botões empilhados e um campo de texto; e a mesma com o celular deitado
  abre MainActivity; sleep 10; adb shell am start -n $P/.MainActivity --es acao teste_baixar >/dev/null; ESPERA=4 foto "t${T}_90_baixar"; voltar; voltar; sleep 1
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3
  abre AjustesActivity; sleep 3; for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16; do adb shell input swipe 700 420 700 90 200; sleep 0.4; done; sleep 2; tocar "Diagn"; sleep 3; tocar "completo"; ESPERA=6 foto "t${T}_74_relatorio_deitado"; voltar; voltar
  adb shell settings put system user_rotation 0; sleep 2
  adb logcat -d -v time | grep -c "FATAL EXCEPTION" > $OUT/quedas_$T.txt
elif [ -n "$EXTRAS" ]; then
  # telas menos usadas, no tamanho do celular dele
  T=$TEMAS; adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural; adb shell wm size 720x1520; adb shell wm density 320; sleep 3; adb shell am force-stop $P
  adb shell am start -W -n $P/.CapituloActivity --es slug pc-100 --es capitulo f1 >/dev/null; sleep 4; tocar "Baixar o cap"; ESPERA=4 foto "t${T}_79_baixar_capitulo"; tocar "Econ" ; ESPERA=2 foto "t${T}_79_baixar_economica"; voltar; sleep 1
  tocar "Continuar"; sleep 8; adb shell input tap 306 580; ESPERA=3 foto "t${T}_77_qualidade"; voltar; voltar; sleep 1
  abre AjustesActivity; ESPERA=4 foto "t${T}_72_ajustes"; for q in "Qualidade ao assistir" "Nos dados m" "carregar"; do tocar "$q"; ESPERA=3 foto "t${T}_73_$(echo $q | tr -d ' ' | cut -c1-9)"; voltar; sleep 1; done
  for i in 1 2 3 4 5; do adb shell input swipe 360 1100 360 300 250; done; sleep 1; tocar "Diagn"; sleep 3; adb shell input swipe 360 1300 360 760 500; ESPERA=2 foto "t${T}_74_diagnostico_rolado"; tocar "Relat" ; ESPERA=6 foto "t${T}_74_relatorio"; voltar; voltar; sleep 1
  lista; tocar "Curso: "; sleep 2; tocar "Buscar curso"; ESPERA=3 foto "t${T}_84_busca_cursos"; voltar; voltar; voltar
  lista; adb shell input swipe 360 1100 360 420 500; sleep 1; tocar "Original"; ESPERA=2 foto "t${T}_86_ordem"; voltar; sleep 1
  abre InvestigacaoActivity; ESPERA=4 foto "t${T}_81_investigacao"; adb shell input swipe 360 1200 360 700 400; ESPERA=2 foto "t${T}_81_investigacao_rolada"; voltar
  abre MainActivity; sleep 12
  for q in capitulo baixar moderno carregando marcas varias; do
    adb shell am start -n $P/.MainActivity --es acao teste_$q >/dev/null; ESPERA=4 foto "t${T}_90_$q"
    if [ $q = capitulo ]; then adb shell input swipe 360 1100 360 300 400; ESPERA=2 foto "t${T}_90_capitulo_fim"; adb shell input tap 360 700; ESPERA=1 foto "t${T}_90_capitulo_toque"; fi
    if [ $q = marcas ]; then tocar "Renomear em"; tocar "Econ"; ESPERA=1 foto "t${T}_90_marcas_toque"; fi
    voltar; voltar; sleep 1
  done
  # a alça grande (Ajustes > Alça mais visível) e a alça sobre uma página branca
  adb shell am force-stop $P; sed 's|</map>|<boolean name="alca_grande" value="true" /></map>|' /tmp/ui_prefs.xml > /tmp/ui2.xml; por /tmp/ui2.xml shared_prefs/ui.xml
  lista; ESPERA=1 foto "t${T}_95_alca_grande"; tocar "Abrir o menu" && ESPERA=2 foto "t${T}_96_alca_menu" && voltar; abre MainActivity; ESPERA=12 foto "t${T}_97_site"
  adb logcat -d -v time | grep -c "FATAL EXCEPTION" > $OUT/quedas_$T.txt
  adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton; adb shell wm size reset; adb shell wm density reset; sleep 2
fi
if [ "$TEMAS" = 29 ] && [ "$EXTRAS" != 1 ] && [ "$EXTRAS" != folhas ]; then
  # quanto pesa rolar em cada tema, no mesmo emulador e alternando
  medir() {
    adb shell am force-stop $P
    printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><int name=\"tema\" value=\"$1\" /><boolean name=\"dica_alca\" value=\"true\" /><boolean name=\"repaginada_vista\" value=\"true\" /><boolean name=\"repaginada_aviso\" value=\"true\" /><boolean name=\"barra_baixo\" value=\"true\" /></map>" > /tmp/ui_prefs.xml
    por /tmp/ui_prefs.xml shared_prefs/ui.xml
    abre PlaylistsActivity; sleep 8
    adb shell dumpsys gfxinfo $P reset >/dev/null
    for i in 1 2 3 4 5; do adb shell input swipe 540 1700 540 900 250; sleep 0.4; adb shell input swipe 540 900 540 1700 250; sleep 0.4; done
    echo "== tema $1"; adb shell dumpsys gfxinfo $P framestats > /tmp/fs.txt
    grep -E "Total frames|50th perc|90th perc|95th perc|Slow UI" /tmp/fs.txt | head -5
    python3 - <<'PY'
import statistics as s
d=[];v=False;cab=None
for l in open('/tmp/fs.txt'):
    l=l.strip()
    if l=='---PROFILEDATA---': v=not v; cab=None; continue
    if v and l:
        c=l.rstrip(',').split(',')
        if cab is None: cab=c; continue
        if c[0]!='0': continue
        d.append(dict(zip(cab,map(int,c))))
if d:
    ui=[(x['SyncQueued']-x['HandleInputStart'])/1e6 for x in d]; des=[(x['SyncQueued']-x['DrawStart'])/1e6 for x in d]; gl=[(x['FrameCompleted']-x['IssueDrawCommandsStart'])/1e6 for x in d]
    print('quadros',len(d),'interface mediana %.1f ms'%s.median(ui),'| desenhar %.1f ms'%s.median(des),'| mandar para a tela %.1f ms'%s.median(gl))
PY
  }
  for t in 28 29 25 28 29 25; do medir $t; done > $OUT/fluidez_par.txt 2>&1
fi
adb logcat -d -v time '*:E' | grep -E "AndroidRuntime|meuapp|FATAL" | tail -80 > $OUT/erros.txt
adb logcat -d -v time | grep -iE "meuapp|Choreographer|OpenGLRenderer|lowmem" | tail -200 > $OUT/log.txt
ls -la $OUT
