package com.meuapp.player

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * Navegador moderno numa tela própria (menu da aba Site › Abrir no navegador moderno).
 * Só na versão compatível do app. A página é a mesma do [GeckoMotor] usado na aba Site.
 */
class GeckoActivity : AppCompatActivity() {
    private var motor: MotorModerno? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val m = NavegadorModerno.criar(this, OuvinteMotor(fecharTela = { finish() }))
        if (m == null) {
            AlertDialog.Builder(this).setTitle("Navegador moderno")
                .setMessage("O navegador moderno não conseguiu abrir neste celular.")
                .setPositiveButton("OK") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            return
        }
        motor = m
        Ui.margensDoSistema(m.view, topo = true, baixo = true)
        setContentView(m.view)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (!m.voltar()) finish() }
        })
        val pedido = intent.getStringExtra("url")?.takeIf { it.isNotBlank() }
        m.abrir(pedido ?: getSharedPreferences("navegador_moderno", MODE_PRIVATE).getString("ultima", null) ?: "https://www.google.com/")
    }

    override fun onDestroy() {
        motor?.fechar(); motor = null
        super.onDestroy()
    }
}
