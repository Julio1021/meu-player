package com.meuapp.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import java.io.ByteArrayOutputStream

/**
 * Botões extras da notificação / tela de bloqueio (escolhidos em Ajustes)
 * e a capa da mídia (dá as cores do cartão e mostra o logotipo do curso).
 */
object ControlesNotif {

    enum class Botao(val id: String, val nome: String) {
        NENHUM("nenhum", "Nenhum"),
        VOLTAR10("mp.voltar10", "Voltar 10 segundos"),
        AVANCAR10("mp.avancar10", "Avançar 10 segundos"),
        VELOCIDADE("mp.velocidade", "Velocidade (1x → 2x)"),
        CONCLUIR("mp.concluir", "Concluir a aula"),
        REPETIR("mp.repetir", "Repetir este vídeo"),
        FECHAR("mp.fechar", "Fechar a aula");

        val comando get() = SessionCommand(id, Bundle.EMPTY)

        companion object { fun de(id: String?) = values().firstOrNull { it.id == id } }
    }

    /** Conjuntos prontos (atalho em Ajustes); "Personalizado" usa as duas escolhas livres. */
    val conjuntos = listOf(
        Triple("Voltar e avançar 10 s", Botao.VOLTAR10, Botao.AVANCAR10),
        Triple("Velocidade e concluir", Botao.VELOCIDADE, Botao.CONCLUIR),
        Triple("Voltar 10 s e velocidade", Botao.VOLTAR10, Botao.VELOCIDADE),
        Triple("Concluir e fechar", Botao.CONCLUIR, Botao.FECHAR),
        Triple("Repetir e concluir", Botao.REPETIR, Botao.CONCLUIR),
        Triple("Só anterior e próximo", Botao.NENHUM, Botao.NENHUM)
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("notificacao", Context.MODE_PRIVATE)
    fun extra1(ctx: Context) = Botao.de(prefs(ctx).getString("extra1", null)) ?: Botao.VOLTAR10
    fun extra2(ctx: Context) = Botao.de(prefs(ctx).getString("extra2", null)) ?: Botao.AVANCAR10
    fun navegacao(ctx: Context) = prefs(ctx).getBoolean("navegacao", true)

    fun definir(ctx: Context, e1: Botao = extra1(ctx), e2: Botao = extra2(ctx), nav: Boolean = navegacao(ctx)) {
        prefs(ctx).edit().putString("extra1", e1.id).putString("extra2", e2.id).putBoolean("navegacao", nav).apply()
        PlaylistService.instancia?.aplicarControles()
    }

    fun nomeConjunto(ctx: Context): String {
        val a = extra1(ctx); val b = extra2(ctx)
        return conjuntos.firstOrNull { it.second == a && it.third == b }?.first
            ?: listOf(a, b).filter { it != Botao.NENHUM }.joinToString(" e ") { it.nome.substringBefore(" (") }.ifBlank { "Nenhum extra" }
    }

    /** Todos os comandos que a notificação pode mandar. */
    val comandos get() = Botao.values().filter { it != Botao.NENHUM }.map { it.comando }

    /** Botões do momento (ícone e nome mudam com o estado: concluída, velocidade, repetir). */
    fun layout(ctx: Context, player: Player?): List<CommandButton> {
        val id = player?.currentMediaItem?.mediaId
        val feito = id?.let { Progresso.de(ctx, it).concluido } == true
        val vel = player?.playbackParameters?.speed ?: 1f
        val repete = player?.repeatMode == Player.REPEAT_MODE_ONE
        return listOf(extra1(ctx), extra2(ctx)).filter { it != Botao.NENHUM }.distinct().map { b ->
            val (icone, nome) = when (b) {
                Botao.VOLTAR10 -> R.drawable.ic_voltar10 to "Voltar 10 segundos"
                Botao.AVANCAR10 -> R.drawable.ic_avancar10 to "Avançar 10 segundos"
                Botao.VELOCIDADE -> R.drawable.ms_velocidade to "Velocidade ${nomeVelocidade(vel)}"
                Botao.CONCLUIR -> (if (feito) R.drawable.ms_check_circulo else R.drawable.ms_check) to (if (feito) "Aula concluída" else "Concluir a aula")
                Botao.REPETIR -> R.drawable.ms_repetir to (if (repete) "Repetindo este vídeo" else "Repetir este vídeo")
                Botao.FECHAR -> R.drawable.ic_fechar to "Fechar a aula"
                Botao.NENHUM -> R.drawable.ms_circulo to ""
            }
            @Suppress("DEPRECATION")
            CommandButton.Builder().setSessionCommand(b.comando).setIconResId(icone).setDisplayName(nome).build()
        }
    }

    // ------------------------------------------------------------ capa

    private val capas = HashMap<Plataforma, ByteArray>()

    /**
     * Capa quadrada: degradê nas cores do site com o logotipo no meio. O Android tira
     * as cores do cartão da tela de bloqueio dessa imagem.
     */
    @Synchronized
    fun capa(ctx: Context, slug: String): ByteArray? = runCatching {
        val p = Plataforma.de(slug)
        capas[p]?.let { return it }
        val (c1, c2, c3) = when (p) {
            Plataforma.QC -> Triple(0xFFFF8A3D.toInt(), 0xFFFF6512.toInt(), 0xFFB83C00.toInt())
            Plataforma.PC -> Triple(0xFF4FD6E8.toInt(), 0xFF17A9C4.toInt(), 0xFF0A5F70.toInt())
            Plataforma.GR -> Triple(0xFF3A438F.toInt(), 0xFF1B2270.toInt(), 0xFF0A0E3A.toInt())
            Plataforma.FC -> Triple(0xFF3D86FF.toInt(), 0xFF0A5BEA.toInt(), 0xFF00296B.toInt())
            Plataforma.DC -> Triple(0xFFFF5E5E.toInt(), 0xFFD7262E.toInt(), 0xFF6E0E12.toInt())
            Plataforma.CJ -> Triple(0xFFE6AE66.toInt(), 0xFFB7762F.toInt(), 0xFF5E3410.toInt())
            Plataforma.EV -> Triple(0xFF5A9BF0.toInt(), 0xFF1F5FBF.toInt(), 0xFF0C2E6B.toInt())
            Plataforma.EM -> Triple(0xFF6BB787.toInt(), 0xFF0F8A4B.toInt(), 0xFF022B27.toInt())
            Plataforma.EO -> Triple(0xFFE0626A.toInt(), 0xFFA3161F.toInt(), 0xFF4A070C.toInt())
            Plataforma.EC -> Triple(0xFFA996F5.toInt(), 0xFF7A62E0.toInt(), 0xFF332A8F.toInt())
            Plataforma.VK -> Triple(0xFFFF6B7C.toInt(), 0xFFFF2B42.toInt(), 0xFF9C0F24.toInt())
            Plataforma.YT -> Triple(0xFFFF5C6E.toInt(), 0xFFFF0033.toInt(), 0xFF8A0019.toInt())
            Plataforma.OK -> Triple(0xFFFFA94D.toInt(), 0xFFEE8208.toInt(), 0xFF8A4300.toInt())
            Plataforma.TB -> Triple(0xFF7BA4FF.toInt(), 0xFF2F6BFF.toInt(), 0xFF12307F.toInt())
        }
        val t = 600
        val bmp = Bitmap.createBitmap(t, t, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p0 = Paint(Paint.ANTI_ALIAS_FLAG)
        p0.shader = LinearGradient(0f, 0f, t.toFloat(), t.toFloat(), intArrayOf(c1, c2, c3), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, t.toFloat(), t.toFloat(), p0)
        // brilho suave no alto (efeito de vidro)
        p0.shader = RadialGradient(t * 0.2f, t * 0.1f, t * 0.7f, 0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, t.toFloat(), t.toFloat(), p0)
        // logotipo com cantos arredondados, sombra e borda clara
        val logo = BitmapFactory.decodeResource(ctx.resources, p.logo)
        val lado = t * 0.46f
        val r = RectF((t - lado) / 2, (t - lado) / 2, (t + lado) / 2, (t + lado) / 2)
        val raio = lado * 0.24f
        val sombra = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000; setShadowLayer(t * 0.05f, 0f, t * 0.015f, 0x66000000) }
        cv.drawRoundRect(r, raio, raio, sombra)
        val pl = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        pl.shader = android.graphics.BitmapShader(Bitmap.createScaledBitmap(logo, lado.toInt(), lado.toInt(), true), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            .apply { setLocalMatrix(android.graphics.Matrix().apply { setTranslate(r.left, r.top) }) }
        cv.drawRoundRect(r, raio, raio, pl)
        cv.drawRoundRect(r, raio, raio, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = t * 0.008f; color = 0x99FFFFFF.toInt()
        })
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray().also { capas[p] = it }
    }.getOrNull()

    /** Nome curto do site (linha de baixo da notificação). */
    fun nomeSite(slug: String) = when (Plataforma.de(slug)) {
        Plataforma.QC -> "Qconcursos"
        Plataforma.GR -> "Gran Cursos"
        Plataforma.FC -> "Focus Concursos"
        Plataforma.DC -> "Direção Concursos"
        Plataforma.PC -> "pCloud"
        Plataforma.CJ -> "Carreiras Jurídicas"
        Plataforma.EV -> "Estratégia Vestibulares"
        Plataforma.EM -> "Estratégia Militares"
        Plataforma.EO -> "Estratégia OAB"
        Plataforma.EC -> "Estratégia Concursos"
        Plataforma.VK -> "VK Vídeo"
        Plataforma.YT -> "YouTube"
        Plataforma.OK -> "OK.ru"
        Plataforma.TB -> "TeraBox"
    }

    fun nomeVelocidade(v: Float) = (if (v % 1f == 0f) v.toInt().toString() else "%.2f".format(v).trimEnd('0').trimEnd(',', '.').replace('.', ',')) + "x"

    /** Próxima velocidade do ciclo do botão da notificação. */
    fun proximaVelocidade(v: Float): Float {
        val ciclo = floatArrayOf(1f, 1.25f, 1.5f, 1.75f, 2f)
        return ciclo.firstOrNull { it > v + 0.01f } ?: 1f
    }
}
