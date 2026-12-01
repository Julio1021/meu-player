package com.meuapp.player

/**
 * Tema "Verde": verde-floresta sólido (sem transparência) com destaque em
 * âmbar — o quente do âmbar realça o verde sem brigar com ele.
 */
object Verde {
    private val cores: Map<Int, Int> by lazy {
        mapOf(
            R.color.mp_fundo to 0xFF0E2A1F.toInt(),
            R.color.mp_superficie to 0xFF163B2C.toInt(),
            R.color.mp_superficie2 to 0xFF1F4A38.toInt(),
            R.color.mp_linha to 0xFF2A5A45.toInt(),
            R.color.mp_texto to 0xFFEEF6F0.toInt(),
            R.color.mp_texto2 to 0xFFA9C7B6.toInt(),
            R.color.mp_destaque to 0xFFF5B841.toInt(),
            R.color.mp_destaque_suave to 0x33F5B841,
            R.color.mp_sobre_destaque to 0xFF1E1606.toInt(),
            R.color.mp_alerta to 0xFFFFD166.toInt(),
            R.color.mp_alerta_suave to 0x2BFFD166,
            R.color.mp_ok to 0xFF7EE0A3.toInt(),
            R.color.mp_ok_suave to 0x297EE0A3,
            R.color.mp_erro to 0xFFFF7B6B.toInt(),
            R.color.mp_erro_suave to 0x29FF7B6B,
            R.color.mp_nav to 0xF2123528.toInt(),
            R.color.mp_miniatura to 0xFF1F4A38.toInt(),
            R.color.mp_card_inicio to 0xFF1E6B4A.toInt(),
            R.color.mp_card_fim to 0xFF2E8B62.toInt()
        )
    }

    fun cor(id: Int): Int? = cores[id]
}
