# Meu Player

Player Android (Kotlin) para cursos e playlists do YouTube em um só
lugar: Estratégia, Qconcursos, VK e playlists do YouTube, com progresso
por vídeo, retomar de onde parou, qualidade automática, segundo plano,
download e pCloud.

<!-- controle de infra: só texto, sem código -->

## Extração do YouTube (resiliente)

Sem API oficial, a lista de vídeos é lida da página da playlist. Essa
leitura vive separada em `YtExtracao.kt` — só texto, sem rede, sem tela
e sem player — com testes de unidade. A cadeia é: página
(`ytInitialData` + continuações) → feed RSS → erro claro em pt-BR
(sem vídeos, playlist privada sem login, layout mudou ou erro de rede).
O player, o segundo plano e a qualidade automática não mudam.

```bash
gradle testDebugUnitTest  # testes da extração, sem emulador
gradle assembleDebug      # APK em app/build/outputs/apk/debug/
```
