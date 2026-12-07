# Meu Player

Player Android (Kotlin) para cursos e playlists do YouTube em um só
lugar: Estratégia, Qconcursos, VK e playlists do YouTube, com progresso
por vídeo, retomar de onde parou, qualidade automática, segundo plano,
download e pCloud.

## Extração do YouTube (resiliente)

Sem API oficial, a lista de vídeos é lida da página da playlist. Essa
leitura vive separada em `YtExtracao.kt` — só texto, sem rede, sem tela
e sem player — com testes de unidade. A cadeia é: página
(`ytInitialData` + continuações) → feed RSS → erro claro em pt-BR
(sem vídeos, playlist privada sem login, layout mudou ou erro de rede).
O player, o segundo plano e a qualidade automática não mudam.

## Segundo plano do YouTube (v10.5)

Na v10.4 o Voltar dava `finish()` e destacava a WebView do motor — e no
aparelho real o vídeo pausava mesmo com 2º plano ligado (provado por
prints). Na v10.5 o Voltar mantém a tela do player viva na pilha (sem
`finish()`, sem destacar a WebView) e traz a lista para frente por cima
dela; a notificação traz o player de volta e o X da notificação fecha.
A `YoutubeActivity` passou de `singleTask` para `singleTop` para não
destruir o player ao trazer a lista para frente. Cada Voltar registra a
decisão em `yt_fundo_log.txt` — veja em Ajustes > Sobre > "Diagnóstico
do 2º plano do YouTube" (ver e copiar).

<!-- retrigger: build da branch falhou 8x sem log acessível; este commit só re-dispara o CI -->

```bash
gradle testDebugUnitTest  # testes da extração, sem emulador
gradle assembleDebug      # APK em app/build/outputs/apk/debug/
```
