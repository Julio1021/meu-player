package com.meuapp.player

import android.content.Context
import android.os.PowerManager

/**
 * Acende a tela pelo botão do fone quando o player está com a trava de toque (cadeado).
 * Com a trava ligada a tela do player aparece por cima da tela de bloqueio, então o
 * clique no fone com a tela apagada só acende — o vídeo segue tocando, sem pausar.
 */
object Despertar {
    /** A trava do player está ligada (o player aceita aparecer sobre a tela de bloqueio). */
    @Volatile var ativo = false

    /** A tela está apagada e a trava ligada: o botão do fone deve acender em vez de pausar. */
    fun deveAcender(ctx: Context): Boolean =
        ativo && ctx.getSystemService(PowerManager::class.java)?.isInteractive == false

    @Suppress("DEPRECATION")
    fun acender(ctx: Context) {
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return
        runCatching {
            // o único jeito de um serviço ligar a tela: trava "de tela" com ACQUIRE_CAUSES_WAKEUP;
            // solta logo — depois quem mantém a tela acesa é o próprio vídeo tocando
            pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "meuplayer:acender").acquire(3_000)
        }
    }
}
