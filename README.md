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

## Segundo plano do YouTube (v10.6)

O navegador do Android pausa a mídia de uma página que fica sem tela (v10.4).
A v10.5 contornava isso deixando o player vivo por baixo da lista, o que
prendia a navegação. Na v10.6 o Voltar fecha o player normalmente e a página
do vídeo vai, escondida (invisível, 1 px), para a tela que aparecer em seguida
(`YtMotor.hospedar`, chamado pelo `App` a cada tela). Assim ela nunca fica sem
tela e a navegação é a de sempre. O player fecha de vez quando o usuário pausou,
o 2º plano está desligado, a playlist terminou ou o vídeo deu erro. Cada Voltar
fica registrado em Ajustes > Sobre > "Diagnóstico do 2º plano do YouTube".

## Estratégia Concursos: login sempre o atual (v11.4)

- A aba Site agora troca o login guardado do Estratégia Concursos pelo que o site está usando: cabeçalhos de login antigos (Session, Personificado) que o site não manda mais deixam de ir junto com o novo.
- Abrir a aula e renovar o link do vídeo usam o mesmo pedido (`urlAulaEc`), com teste que garante isso.
- Quando o servidor nega o link novo, o player não insiste a cada tentativa (espera 30 s) e a tela diz para entrar no Estratégia pela aba Site.

## Revisão minuciosa (v11.1)

Sem mudar o visual Coruja nem os ícones, uma revisão do app inteiro:
- **Progresso**: gravado fora da tela, num só arquivo à prova de corte de
  energia (`AtomicFile`); um arquivo estragado é guardado à parte e avisado.
- **Player**: o próximo vídeo continua de onde você parou; fechar a janela
  flutuante pausa; queda curta de rede não recarrega o vídeo; o erro que
  aconteceu com a tela fechada aparece ao voltar; a pré-carga não fica
  ligando e desligando.
- **Cursos**: o índice do Qconcursos, do Gran e do pCloud não é pedido de
  novo a cada volta à tela; o Atualizar do capítulo mostra que está
  trabalhando e avisa quando falha; a lista nunca mostra a resposta atrasada
  de outro curso.
- **Sites**: login vencido do Qconcursos é reconhecido (antes virava erro de
  leitura) e os links não somem se a atualização falhar; o Gran explica quando
  demora demais; a pasta do pCloud é conferida antes de enviar; a validade do
  código do VK é lida dos dois jeitos que o VK manda.
- **Downloads**: a fila não trava quando o Android 15 pausa os downloads;
  cancelar durante a junção remove da lista; miniaturas que não saem não
  ficam sendo tentadas sem parar.
- **YouTube**: o celular volta a dormir quando o vídeo dá erro ou o timer
  pausa no fim.
- **Outros**: o teclado não cobre mais o login dos sites no Android 15;
  diálogos e o aviso de reprodução não derrubam o app ao fechar a tela.

## Visual novo: Coruja (v11.0)

Dois temas tirados das cores dos ícones da coruja, que viram o padrão na
primeira abertura (o tema segue o ícone escolhido): **Coruja Noite**
(azul-marinho `#091C32` e ouro `#E5C068`, do ícone azul) e **Coruja
Prata** (prata `#E9ECF0`, azul-marinho `#163A66` e ouro, do ícone cinza).
Um aviso na primeira vez oferece "Voltar ao anterior". O fundo ganhou a
trama de losangos do ícone, bem leve, e o cartão de progresso virou o
próprio ícone: azul-marinho com moldura dourada e a trama por cima, com o
número grande à esquerda. Letras novas, livres (licenças em `licencas/`):
Bricolage Grotesque nos títulos e Figtree no resto; os rótulos de seção
deixaram de ser em maiúsculas. Os ícones da coruja não mudaram. O player,
o 2º plano do YouTube, o VK/pCloud, o progresso, os logins e os
downloads não mudam. Os prints das telas saem pelo workflow
`Prints das telas` (só no ramo `repaginada`).

## Tema Azul Céu (v10.12)

Tema claro novo em Ajustes > Aparência > Tema: fundo quase branco com
leve tom azulado (`#F4FAFF` → `#B9DCFF`), texto azulado escuro (`#0E1E33`)
e destaque no azul vivo do print (`#0174E9`, amostrado do balão de
mensagem; o destaque de texto/ícone é `#0060C2`, escurecido para ler bem
sobre branco). O vidro ficou mais nítido só neste tema: cartões brancos
mais opacos (`#F5FFFFFF` → `#C8FFFFFF`) com borda branca cheia, sobre
brilhos azuis mais fortes no fundo. Os menus também melhoraram: a barra
de navegação ganhou borda na cor do tema e mais elevação, a linha do tema
escolhido fica marcada com o destaque azul, e as folhas (menu do site,
escolha de tema) têm mais espaçamento e o desfoque atrás dos diálogos
subiu de 28dp para 32dp. O player, o 2º plano do YouTube, a qualidade
automática, o VK/pCloud, o progresso e os downloads não mudam.

## Tema Turquesa (v10.53)

Tema claro novo em Ajustes > Aparência > Tema: vidro branco nítido sobre
água clara (`#F2FBFA` → `#D9F3EE` → `#A8E6DC`), texto verde-azulado escuro
(`#0F2A26`) e destaque teal (`#0F766E`, com o turquesa vivo `#14B8A6` no
degradê do cartão de destaque e nos brilhos do fundo). Segue o mesmo
padrão do Azul Céu: cartões brancos mais opacos com borda branca cheia,
sobre brilhos turquesa, ciano e azul-céu. Fica entre o Azul Céu (azul) e
o Esmeralda (verde-folha), calmo para estudo longo. O player, o 2º plano
do YouTube, a qualidade automática, o VK/pCloud, o progresso e os
downloads não mudam.

```bash
gradle testDebugUnitTest  # testes da extração, sem emulador
gradle assembleDebug      # APK em app/build/outputs/apk/debug/
```
