if [ "$EXTRAS" = pcloud ]; then
  adb shell wm size 720x1520; adb shell wm density 320; sleep 3; adb logcat -c
  U='https://oab.estrategia.com/ldi/direito-do-trabalho-para-a-1a-fase-do-exame-de-ordem-oab-pre-edital/?from_type=goal'
  adb shell "am start -W -n $P/.MainActivity --es acao abrir --es url '$U'" >/dev/null; ESPERA=25 foto a_site
  adb shell am start -W -n $P/.PlaylistsActivity >/dev/null; ESPERA=6 foto b_playlists
  adb shell cat /data/data/$P/shared_prefs/curso.xml | sed -E 's/[A-Za-z0-9_-]{60,}/…/g' > $OUT/prefs.txt; adb shell ls /data/data/$P/shared_prefs >> $OUT/prefs.txt
  adb shell "grep -rh OAB /data/data/$P/files --include=*.txt --include=*.log" > $OUT/registro.txt
  adb logcat -d -v time | grep -E "FATAL|AndroidRuntime: |CONSOLE" | cut -c1-300 > $OUT/log.txt
  exit 0
fi
