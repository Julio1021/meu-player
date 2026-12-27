package com.meuapp.player

import com.meuapp.player.ContasVidro.Fatias
import com.meuapp.player.ContasVidro.Forno
import com.meuapp.player.ContasVidro.Receita
import com.meuapp.player.ContasVidro.Tipo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** As contas das peças do tema Vidro Profundo. */
class ContasVidroTest {

    private val dens = 2.75f
    private fun dp(v: Float) = Math.round(v * dens)

    private fun a(p: Int) = p ushr 24
    private fun b(p: Int) = p shr 16 and 255
    private fun g(p: Int) = p shr 8 and 255
    private fun r(p: Int) = p and 255

    /** Cor já multiplicada pelo alfa: nenhuma cor pode passar do alfa (o Android desenharia lixo). */
    private fun conferirCores(nome: String, px: IntArray) =
        px.forEach { p -> assertTrue("$nome: cor maior que o alfa (${Integer.toHexString(p)})", r(p) <= a(p) && g(p) <= a(p) && b(p) <= a(p)) }

    private fun conferirMedidas(nome: String, f: Fatias, w: Int, h: Int) {
        assertEquals("$nome: pontos", f.w * f.h, f.px.size)
        val faceW = f.w - f.foraE - f.foraD; val faceH = f.h - f.foraC - f.foraB
        // esticando, a imagem é dois cantos e o miolo; sem esticar, é do tamanho exato da peça
        if (f.meioX > 0) assertEquals("$nome: largura das fatias", 2 * f.cantoX + f.meioX, faceW) else assertEquals("$nome: largura exata", w, faceW)
        if (f.meioY > 0) assertEquals("$nome: altura das fatias", 2 * f.cantoY + f.meioY, faceH) else assertEquals("$nome: altura exata", h, faceH)
        assertTrue("$nome: cabe na peça", faceW <= w && faceH <= h)
    }

    private val pecas = listOf(
        Triple("cartão", Receita(Tipo.PLACA, 22f, 4.5f), 361f to 80f),
        Triple("cartão aceso", Receita(Tipo.PLACA, 22f, 4.5f, 7f, 0x99C2F23C.toInt()), 361f to 80f),
        Triple("cartão estreito", Receita(Tipo.PLACA, 20f, 4.5f), 50f to 44f),
        Triple("folha", Receita(Tipo.PLACA, 30f, 0f), 393f to 600f),
        Triple("quadro", Receita(Tipo.POCO, 18f), 155f to 58f),
        Triple("tubo", Receita(Tipo.POCO, 5.5f), 320f to 11f),
        Triple("campo alto", Receita(Tipo.POCO, 16f), 341f to 192f),
        Triple("botão branco", Receita(Tipo.GEMA, 26f, 3f, 7f, 0xFFF4F4F5.toInt(), 0.8f), 361f to 58f),
        Triple("redondo aceso", Receita(Tipo.GEMA, 23f, 3f, 7f, 0xFFC2F23C.toInt()), 46f to 46f),
        Triple("gel do tubo", Receita(Tipo.GEMA, 4f, 0f, 3.6f, 0xFFC2F23C.toInt()), 200f to 8f),
        Triple("redondo", Receita(Tipo.BOTAO, 23f, 2.5f, 5f, 0x8C2E3036.toInt(), 0.7f), 46f to 46f),
        Triple("pílula", Receita(Tipo.BOTAO, 17f, 2.5f, 5f, 0x8C2E3036.toInt(), 0.7f), 104f to 34f),
        Triple("mínima", Receita(Tipo.GEMA, 1f, 0f, 3.6f, 0xFFC2F23C.toInt()), 2f to 2f)
    )

    @Test fun `todas as peças saem com medidas e cores válidas`() {
        for (d in floatArrayOf(1f, 1.5f, 2.75f, 3.5f)) pecas.forEach { (nome, rc, m) ->
            val w = Math.round(m.first * d).coerceAtLeast(1); val h = Math.round(m.second * d).coerceAtLeast(1)
            val face = Forno(rc, w, h, d).face()
            conferirMedidas("$nome (face, $d)", face, w, h); conferirCores("$nome (face, $d)", face.px)
            val baixo = Forno(rc, w, h, d).porBaixo()
            if (rc.tipo == Tipo.POCO) { assertNull("$nome: rebaixo não tem camada de baixo", baixo); return@forEach }
            assertNotNull(nome, baixo)
            conferirMedidas("$nome (baixo, $d)", baixo!!, w, h); conferirCores("$nome (baixo, $d)", baixo.px)
        }
    }

    @Test fun `a grossura do cartão aparece verde embaixo e a sombra some nas beiradas da imagem`() {
        val w = dp(361f); val h = dp(80f)
        val f = Forno(Receita(Tipo.PLACA, 22f, 4.5f), w, h, dens).porBaixo()!!
        val meio = f.w / 2
        val grossura = f.px[(f.h - f.foraB + dp(2f)) * f.w + meio]
        assertEquals("a parede é cheia", 255, a(grossura))
        assertTrue("é verde", g(grossura) > r(grossura) + 20 && g(grossura) > b(grossura) + 10)
        // a última linha e as colunas das pontas já não têm sombra (senão apareceria um corte reto)
        for (x in 0 until f.w) assertTrue("sombra cortada embaixo", a(f.px[(f.h - 1) * f.w + x]) <= 6)
        for (y in 0 until f.h) { assertTrue("sombra cortada à esquerda", a(f.px[y * f.w]) <= 6); assertTrue("sombra cortada à direita", a(f.px[y * f.w + f.w - 1]) <= 6) }
    }

    @Test fun `aceso, o cartão ganha a borda na própria cor`() {
        val f = Forno(Receita(Tipo.PLACA, 22f, 4.5f, 7f, 0x99C2F23C.toInt()), dp(361f), dp(80f), dens).porBaixo()!!
        val p = f.px[(f.h - f.foraB + dp(2f)) * f.w + f.w / 2]
        assertTrue("limão: vermelho e verde altos, azul baixo", r(p) > 60 && g(p) > r(p) && b(p) < r(p) / 2)
    }

    @Test fun `o miolo que estica é igual de ponta a ponta na altura`() {
        // as linhas do meio são repetidas pela tela: se fossem diferentes, apareceria uma emenda
        val f = Forno(Receita(Tipo.PLACA, 22f, 4.5f), dp(361f), dp(200f), dens).porBaixo()!!
        assertEquals(2, f.meioY)
        val y1 = f.foraC + f.cantoY; val y2 = y1 + f.meioY - 1
        // (só o que fica por fora da face: ela cobre o resto)
        for (x in (0 until f.foraE) + (f.w - f.foraD until f.w))
            assertTrue("emenda na coluna $x", Math.abs(a(f.px[y1 * f.w + x]) - a(f.px[y2 * f.w + x])) <= 4)
    }

    @Test fun `a luz da beirada não faz degrau na divisa dos cantos`() {
        // cartão baixo (a imagem é do tamanho exato): em volta da linha em que o canto termina, a luz muda aos poucos
        val rc = Receita(Tipo.PLACA, 20f, 4f)
        val w = dp(140f); val h = dp(64f)
        val f = Forno(rc, w, h, dens).face()
        assertEquals("altura exata", 0, f.meioY)
        val larg = f.w; val fim = dp(20f)
        // médias de um trecho, para o grão do vidro não contar
        fun linha(y: Int) = (larg - fim + dp(3f) until larg - dp(4f)).map { g(f.px[y * larg + it]) }.average()
        fun coluna(x: Int) = (h - fim + dp(3f) until h - dp(4f)).map { g(f.px[it * larg + x]) }.average()
        for (d in -4..4) {
            assertTrue("degrau na direita, linha ${fim + d}", Math.abs(linha(fim + d + 1) - linha(fim + d)) < 0.9)
            assertTrue("degrau embaixo, coluna ${fim + d}", Math.abs(coluna(fim + d + 1) - coluna(fim + d)) < 0.9)
        }
    }

    @Test fun `peças de tamanhos parecidos usam a mesma imagem`() {
        val canto = 95; val meio = ContasVidro.MEIO_PLACA
        assertEquals(ContasVidro.tamanhoBase(990, canto, meio, 96), ContasVidro.tamanhoBase(1000, canto, meio, 96))
        // pequena demais para esticar: tamanho exato
        assertEquals(150, ContasVidro.tamanhoBase(150, canto, meio, 96))
        // sem passo: o menor tamanho que tem os cantos e o miolo
        assertEquals(2 * canto + 2 + 1, ContasVidro.tamanhoBase(5000, canto, 2, 0))
        // nunca menor que os cantos e o miolo juntos
        for (t in 1..1200) ContasVidro.tamanhoBase(t, canto, meio, 96).let { b -> assertTrue("$t → $b", b == t || b > 2 * canto + meio) }
    }

    @Test fun `anel e cena têm o tamanho pedido e cores válidas`() {
        val lado = dp(46f)
        val trilho = Forno(Receita(Tipo.GEMA, 0f), lado, lado, dens).anel(6f)
        val gel = Forno(Receita(Tipo.GEMA, 0f, 0f, 7f, 0xFFC2F23C.toInt()), lado, lado, dens).anel(6f, 4f)
        assertEquals(lado * lado, trilho.size); assertEquals(lado * lado, gel.size)
        conferirCores("trilho", trilho); conferirCores("gel", gel)
        assertEquals("o centro do anel é vazado", 0, trilho[(lado / 2) * lado + lado / 2])
        // o gel fica no meio do trilho: no alto do círculo, a 3 dp da beirada
        assertEquals("gel cheio no meio do trilho", 255, a(gel[dp(3f) * lado + lado / 2]))
        val cena = ContasVidro.cena(90, 200)
        assertEquals(90 * 200, cena.size); conferirCores("cena", cena)
        assertTrue("tem luz", cena.any { g(it) > 100 })
    }

    // ------------------------------------------------------------------ o vidro do tema claro

    private val VIDRO_BRANCO = 0xE6FFFFFF.toInt()
    private val pecasClaras = pecas.map { (nome, rc, m) -> Triple("$nome, no claro", rc.copy(claro = true, cor = if (rc.tipo == Tipo.BOTAO) VIDRO_BRANCO else rc.cor), m) } + listOf(
        Triple("botão preto", Receita(Tipo.GEMA, 26f, 3f, 7f, 0xFF1B1C20.toInt(), 0.8f, true), 361f to 58f),
        Triple("bolha do menu", Receita(Tipo.BOTAO, 31f, 2.5f, 5f, VIDRO_BRANCO, 0.9f, true), 65f to 62f),
        Triple("bolha do menu, larga", Receita(Tipo.BOTAO, 31f, 2.5f, 5f, VIDRO_BRANCO, 0.9f, true), 88f to 62f)
    )

    /** O que aparece na tela quando a camada [p] cobre a cor [fundo] (de 0 a 255): vermelho, verde e azul. */
    private fun sobre(p: Int, fundo: Int) = intArrayOf(r(p), g(p), b(p)).map { it + fundo * (255 - a(p)) / 255.0 }

    @Test fun `no claro, todas as peças saem com medidas e cores válidas`() {
        for (d in floatArrayOf(1f, 2f, 2.75f, 3.5f)) pecasClaras.forEach { (nome, rc, m) ->
            val w = Math.round(m.first * d).coerceAtLeast(1); val h = Math.round(m.second * d).coerceAtLeast(1)
            val face = Forno(rc, w, h, d).face()
            conferirMedidas("$nome (face, $d)", face, w, h); conferirCores("$nome (face, $d)", face.px)
            val baixo = Forno(rc, w, h, d).porBaixo()
            if (rc.tipo == Tipo.POCO) { assertNull("$nome: rebaixo não tem camada de baixo", baixo); return@forEach }
            conferirMedidas("$nome (baixo, $d)", baixo!!, w, h); conferirCores("$nome (baixo, $d)", baixo.px)
        }
    }

    @Test fun `no claro, a sombra some antes da beirada da imagem e a borda do vidro é verde`() {
        for ((nome, rc, m) in pecasClaras.filter { it.second.tipo != Tipo.POCO && it.second.esp > 0f }) {
            val f = Forno(rc, dp(m.first), dp(m.second), dens).porBaixo()!!
            // um corte reto na sombra se veria muito no branco: no máximo dois níveis de cor
            fun leve(p: Int) = sobre(p, 235).all { Math.abs(it - 235) <= 2.5 }
            for (x in 0 until f.w) assertTrue("$nome: sombra cortada embaixo", leve(f.px[(f.h - 1) * f.w + x]))
            for (y in 0 until f.h) assertTrue("$nome: sombra cortada dos lados", leve(f.px[y * f.w]) && leve(f.px[y * f.w + f.w - 1]))
            for (x in 0 until f.w) assertTrue("$nome: sombra cortada em cima", leve(f.px[x]))
        }
        val f = Forno(Receita(Tipo.PLACA, 24f, 5f, claro = true), dp(361f), dp(80f), dens).porBaixo()!!
        val parede = f.px[(f.h - f.foraB + dp(2.5f)) * f.w + f.w / 2]
        assertEquals("a parede é cheia", 255, a(parede))
        assertTrue("é verde", g(parede) > r(parede) + 30 && g(parede) > b(parede) + 20)
    }

    @Test fun `no claro, a beirada escurece em volta e a luz se junta do lado oposto`() {
        val f = Forno(Receita(Tipo.PLACA, 24f, 5f, claro = true), dp(361f), dp(120f), dens).face()
        val x = f.w / 2
        fun verde(y: Int) = sobre(f.px[y * f.w + x], 250)[1]
        fun vermelho(y: Int) = sobre(f.px[y * f.w + x], 250)[0]
        // embaixo: escura junto da borda, clara a 3 dp dela e outra vez mais escura logo depois
        val beira = vermelho(f.h - 1 - dp(1.4f)); val junta = vermelho(f.h - 1 - dp(3f)); val depois = vermelho(f.h - 1 - dp(7f))
        assertTrue("a luz se junta perto da borda de baixo ($beira, $junta, $depois)", junta > beira + 8 && junta > depois + 3)
        assertTrue("a beirada é esverdeada", verde(f.h - 1 - dp(1.4f)) > beira + 5)
        // em cima não há essa faixa: só a beirada e a quina do chanfro
        assertTrue("a quina do chanfro aparece", vermelho(dp(6.2f)) < vermelho(dp(12f)) - 3)
        // o miolo não é guardado: a camada já acabou bem antes dele
        for (i in 0 until f.w) assertTrue("sobrou luz no miolo", a(f.px[(f.cantoY) * f.w + i]) == 0 || i < dp(34f) || i > f.w - dp(34f))
    }

    @Test fun `no claro, a beirada também não faz degrau na divisa dos cantos`() {
        val w = dp(140f); val h = dp(64f)
        val f = Forno(Receita(Tipo.PLACA, 20f, 4f, claro = true), w, h, dens).face()
        val fim = dp(20f)
        fun linha(y: Int) = (f.w - fim + dp(3f) until f.w - dp(9f)).map { sobre(f.px[y * f.w + it], 250)[0] }.average()
        fun coluna(x: Int) = (h - fim + dp(3f) until h - dp(9f)).map { sobre(f.px[it * f.w + x], 250)[0] }.average()
        for (d in -4..4) {
            assertTrue("degrau na direita, linha ${fim + d}", Math.abs(linha(fim + d + 1) - linha(fim + d)) < 1.2)
            assertTrue("degrau embaixo, coluna ${fim + d}", Math.abs(coluna(fim + d + 1) - coluna(fim + d)) < 1.2)
        }
    }

    @Test fun `a luz do claro tinge o branco sem escurecer a cor dela`() {
        val cena = ContasVidro.cena(90, 200, claro = true)
        assertEquals(90 * 200, cena.size); conferirCores("cena clara", cena)
        // sobre o branco, a cor mais forte da luz continua no máximo: só o resto diminui
        cena.forEach { p -> assertTrue("a cena escureceu o branco", sobre(p, 255).max() >= 252) }
        assertTrue("e a luz aparece", cena.any { a(it) > 80 })
    }

    @Test fun `a imagem encaixada no vidro só escurece na beirada`() {
        val w = dp(150f); val h = dp(84f)
        val comum = Forno(Receita(Tipo.POCO, 14f), w, h, dens).face()
        val imagem = Forno(Receita(Tipo.POCO, 14f, semChao = true), w, h, dens).face()
        fun meio(f: ContasVidro.Fatias) = a(f.px[f.h / 2 * f.w + f.w / 2])
        assertTrue("o rebaixo comum tem fundo escuro", meio(comum) > 45)
        assertTrue("o meio da imagem fica como é", meio(imagem) <= 3)
        val alto = a(imagem.px[dp(1.5f) * imagem.w + imagem.w / 2]); val baixo = a(imagem.px[(imagem.h - 1 - dp(4f)) * imagem.w + imagem.w / 2])
        assertTrue("a beirada de cima faz sombra ($alto) e a de baixo não ($baixo)", alto > 70 && baixo < 12)
        conferirCores("imagem encaixada", imagem.px)
    }

    @Test fun `o gel de um trilho usa a mesma imagem em qualquer largura`() {
        val gel = Receita(Tipo.GEMA, 4f, 0f, 3.6f, 0xFF86C21F.toInt(), claro = true)
        assertTrue(gel.gel); assertEquals(ContasVidro.MEIO, ContasVidro.meioLargura(gel))
        // já a peça cheia do claro tem a luz mais forte a 62% da largura; a do escuro é igual de ponta a ponta
        assertEquals(ContasVidro.MEIO_BOTAO, ContasVidro.meioLargura(Receita(Tipo.GEMA, 26f, 3f, claro = true)))
        assertEquals(ContasVidro.MEIO, ContasVidro.meioLargura(Receita(Tipo.GEMA, 26f, 3f)))
    }
}
