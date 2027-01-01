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


## Tema Constância (v11.61)

Tema claro novo em Ajustes > Aparência > Tema, baseado na imagem de
metas que o Júlio enviou: vidro branco nítido sobre um degradê
verde-lima — branco/verde bem clarinho embaixo e à esquerda, subindo
em degradê diagonal para o verde-lima claro e vivo no canto superior
direito (`#F7FEEB` → `#EFFFD0` → `#E2F9B8`, com brilhos lima
`#BFFF3C`/`#D9F99D`). Texto preto esverdeado (`#101408`), destaque
verde escuro legível (`#3F7A00`) e o lima vivo (`#C2FF47` amostrado da
imagem) no degradê do cartão de destaque (`#C6FF4D` → `#8FE000` →
`#5FA300`), cujo conteúdo é preto, como os títulos e a pílula
"Constância" da imagem. O player, o 2º plano do YouTube, a qualidade
automática, o VK/pCloud, o progresso e os downloads não mudam.

### Ajuste fino (v11.62)

O Constância foi refeito medindo as cores na própria imagem: o fundo
passa a ser cinza-claro neutro (`#EDEDEF` → `#DADADC`), sem verde; o
verde-lima fica só dentro do cartão principal, num brilho suave que nasce
no canto superior direito (`#D6FB9C` → `#E2FCB8` → branco). Os cartões
são brancos quase opacos, com um toque de lima no canto, e o contorno é
fino: fio cinza bem leve por fora e reflexo branco por dentro, cantos bem
arredondados. O destaque é o preto (`#0E0E10`) com o limão fluorescente
(`#B6FF3E`) por cima, como a pílula "Constância" (botões, interruptores,
ícones do cartão principal); texto quase preto (`#0C0C0E`) e secundário
cinza (`#66676B`); pílulas suaves em limão translúcido; a barra de baixo
é vidro branco com o item ativo numa pílula branca. Os outros temas não
mudam.

### Limão só no que está ligado (v11.63)

O limão fluorescente (`#B6FF3E`) passa a marcar só o que está ligado ou
selecionado: os botões ligados do player (velocidade fora de 1x,
qualidade fixa, timer, download, aula concluída) ficam com o círculo em
limão e o ícone preto; a aba aberta da barra de baixo e do menu lateral,
a aula que está tocando, o curso aberto, a última aula vista, o tema
escolhido, o filtro dos downloads e a ordem dos capítulos fora da
original também. Os interruptores ligados ganham trilho em limão e
bolinha preta. O resto fica neutro: cartões comuns brancos, sem verde, e
pílulas, selos e contadores em cinza bem claro. O cartão principal
continua com o brilho lima no canto, como na imagem. Falha de download
segue em vermelho. Os outros temas não mudam.

## Tema Vidro Profundo (v17.2)

Tema escuro em Ajustes > Aparência > Tema, com o vidro do app Carteira:
placas com grossura (borda verde embaixo), luz no alto e sombra; casas,
campos e barras de progresso cavados na placa; botões com relevo, que
afundam no toque. Limão (`#C2F23C`) só no que está ligado. O fundo é
grafite com luzes verdes paradas na tela, e o brilho dos cartões muda ao
rolar. A tela de trás recua quando uma folha ou janela abre. "A luz
acompanha o celular" (Ajustes) vem desligada.

- `ContasVidro.kt`: a conta da luz de cada peça, em Kotlin puro (sem
  shader: funciona igual do Android 7 em diante), testada em
  `ContasVidroTest`.
- `VidroProfundo.kt`: cada peça é calculada uma vez, guardada em fatias
  e só copiada na tela; `Palco` cuida da luz ao rolar.
- `VidroPecas.kt` e `VidroJanelas.kt`: anel, tubo, interruptor, barra,
  menu, janelas e folhas.

Nos outros temas nada disso é usado: as telas passam por `Ui.rebaixo`,
`Ui.cheio`, `Ui.lamina`…, que devolvem o fundo liso de sempre.

### Claro, e a bolha da aba (v17.3)

"Vidro Profundo Claro": as mesmas peças em vidro branco polido, sobre um
cinza bem claro com luzes verdes. O branco não tem para onde brilhar mais,
então a forma vem do que escurece em volta: beirada esverdeada, quina do
chanfro, sombra em três distâncias e, do lado oposto à luz, a faixa branca
onde ela se junta (contas à parte em `ContasVidro.kt`, `Receita.claro`).
Botão principal preto; texto em destaque no verde-escuro `#4D7C0F`, que nas
peças acesas vira o verde vivo `#86C21F` (`VidroProfundo.gel`). Só nele: a
marca de aula concluída é uma conta de vidro (`MarcaVidro`), a capa fica
embaixo da lâmina (`ImagemSobVidro`) e as trocas de tela não passam pelo preto.

Regra dos menus, nos dois temas: a aba aberta é uma **bolha de vidro**
(`VidroProfundo.bolha`), com o ícone na cor do tema, como no app Carteira.
Nunca uma peça preta ou branca inteira. No menu de baixo ela corre de uma
aba à outra como uma gota (`PlacaViva.moverPilula`). A alça do menu lateral,
no claro, é um tubo de gel verde.

```bash
gradle testDebugUnitTest  # testes da extração, sem emulador
gradle assembleDebug      # APK em app/build/outputs/apk/debug/
```

## Login do pCloud em navegador interno antigo (v17.4)

No WebView 91 (Qin 3 Ultra) a página de login ficava só com o logotipo: um
arquivo do site usa o bloco `static { }` das classes (Chrome 94), erro de
escrita que invalida o arquivo inteiro. Antes do 94, `CompatSite.jsTraduzido`
baixa os `.js` do pCloud e entrega com esse bloco traduzido (`JsCompat`),
junto com `complementos.js`. Em navegador atualizado nada muda.

Se a página ainda ficar vazia, o app anota o motivo no relatório e oferece
"Entrar pelo navegador": a volta (`pace-pcloud://oauth`) entra por
`PcloudVoltaActivity`, que só aceita o login pedido há pouco por este app
(`state`, de uso único).

## Estratégia OAB (v17.5)

`oab.estrategia.com` usa o mesmo servidor do Carreiras Jurídicas, com
`x-vertical: oab` e login guardado à parte (`cab_oab`). A página chega pronta
do servidor, por isso o app não espera os pedidos dela: ao ver o curso,
`lerCursoOab` lê a lista e os vídeos do capítulo aberto. Se o acesso guardado
venceu, o pedido é refeito só com a sessão da conta (cookie).

Desde a 17.6, se a lista vem com capítulos sem nenhuma aula, ela é lida também
só com a sessão da conta e vale a mais completa (`tocOab`). O que o servidor
não entrega à conta nos dois jeitos não aparece nas Playlists.

## Pacotes do Estratégia Concursos (v17.7)

`/app/dashboard/pacote/{n}` vira um cartão só nas Playlists (`ep-{n}`), com as
matérias dentro; cada matéria continua sendo o curso `ec-{n}`. As matérias são
os links `/dashboard/cursos/{n}` da página (`assets/pacote.js`), relidos até
pararem de aumentar. Se o app acha, entre os pedidos da página, a lista do
servidor com os mesmos números, guarda esse endereço e passa a atualizar
sozinho (`EcPacote.doServidor`). Pacotes e as matérias deles não contam no
limite de 30 cursos da lista.

## Pular silêncios (v17.8)

`CorteSilencio` encurta as pausas do som (janelas de 10 ms; o limite acompanha
a voz e o ruído de cada aula) e `CadeiaSilencio` o liga ao Media3 no lugar do
corte de fábrica, informando cada corte só quando ele é ouvido, para a imagem
não saltar antes do som. Ligado, o som fica pronto 1 s à frente (`FolgaSilencio`):
sem isso, aparelho lento ficava mudo enquanto descartava a pausa. Vale no player das playlists e no das aulas baixadas;
o do YouTube e o do site não passam por aqui.

## Motor de vídeo: Media3 1.11.2 (v18.0)

Precisa de `compileSdk` 36, AGP 8.10 e Kotlin 2.2. Corrige na origem o Sonic que
travava ao trocar de velocidade (`TrocaVelocidadeTest` avisa se voltar), descarta
melhor quadros atrasados e acorda menos o processador. `VigiaVelocidade` confere
a aula por 15 s depois de cada troca de velocidade. O que acabou de passar (10 a
60 s, conforme a memória) fica guardado: voltar 10 s não baixa de novo.
