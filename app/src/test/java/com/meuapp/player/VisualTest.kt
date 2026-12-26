package com.meuapp.player

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], qualifiers = "w360dp-h760dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VisualTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val titulos = listOf("001 - Agências Reguladoras na Organização da Administração Pública - Lei 13.848 de 2019",
        "003 - Dicas de Organização da Administração Pública - Fundações Públicas", "004 - Poder de Polícia",
        "005 - Poder normativo, hierárquico e disciplinar", "006 - Poder Vinculado e Poder Discricionário", "007 - Abuso de Poder", "008 - Proporcionalidade",
        "009 - Dicas de Contratos Administrativos - Lei nº 14.133 de 2021 - Cláusulas Exorbitantes e Equilíbrio", "010 - Conceito e classificação dos atos administrativos",
        "Dicas de Organização da Administração Pública - Administração Indireta")

    @Before
    fun dados() {
        app.getSharedPreferences("vk", Context.MODE_PRIVATE).edit().putString("uid", "1").commit()
        val d = File(app.filesDir, "cursos/vk-1").apply { mkdirs() }
        File(d, "indice.json").writeText(JSONObject().put("listas", JSONArray().put(JSONObject().put("id", "55").put("t", "DA - Thamiris").put("n", titulos.size))).toString())
        File(d, "lista_55.json").writeText(JSONObject().put("v", JSONArray().apply {
            titulos.forEachIndexed { i, t -> put(JSONObject().put("k", "1_${100 + i}").put("t", t).put("d", 1800 + i * 61).put("q", JSONArray().put("mp4_720")).put("h", "https://x/y.m3u8")) }
        }).toString())
    }

    private fun esperar(ms: Long = 1500) { val f = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < f) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) } }

    private fun abrir(): Activity {
        val a = Robolectric.buildActivity(CapituloActivity::class.java, Intent(app, CapituloActivity::class.java).putExtra("slug", "vk-1").putExtra("capitulo", "55")).setup().get()
        esperar(2500)
        return a
    }
    private fun foto(v: View, nome: String, w: Int, h: Int, modo: Int = View.MeasureSpec.EXACTLY) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, modo))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.DKGRAY); v.draw(c)
        val o = java.io.ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 72, o)
        java.util.Base64.getEncoder().encodeToString(o.toByteArray()).chunked(3000).forEachIndexed { i, x -> println("IMG|$nome|$i|$x|") }
        println("FOTO $nome ${b.width}x${b.height}")
    }
    private fun <T : View> achar(v: View, cond: (View) -> Boolean): T? {
        if (cond(v)) @Suppress("UNCHECKED_CAST") return v as T
        if (v is ViewGroup) for (i in 0 until v.childCount) achar<T>(v.getChildAt(i), cond)?.let { return it }
        return null
    }
    private fun todos(v: View): List<String> = (if (v is TextView && v.text.isNotEmpty()) listOf(v.text.toString()) else emptyList()) +
        (if (v is ViewGroup) (0 until v.childCount).flatMap { todos(v.getChildAt(it)) } else emptyList())
    private fun texto(v: View, t: String) = achar<TextView>(v) { it is TextView && it.text.toString().contains(t) }
    private fun janela(): Dialog = ShadowDialog.getLatestDialog()
    private fun linha(a: Activity, t: String): View { var v: View = texto(a.window.decorView, t)!!; while (!v.isLongClickable) v = v.parent as View; return v }

    private fun roteiro(sufixo: String) {
        val a = abrir()
        println("TEXTOS " + todos(a.window.decorView).joinToString(" / "))
        foto(a.window.decorView, "tela$sufixo", 720, 1520)
        assertTrue(texto(a.window.decorView, "003") != null)
        assertTrue(texto(a.window.decorView, "s/nº") != null)
        linha(a, "Fundações").performLongClick(); esperar(500)
        foto(janela().window!!.decorView, "menu$sufixo", 720, 1520)
        texto(janela().window!!.decorView, "Renomear")!!.let { var v: View = it; while (!v.isClickable) v = v.parent as View; v.performClick() }
        esperar(500)
        val d = janela()
        foto(d.window!!.decorView, "renomear003$sufixo", 720, 940, View.MeasureSpec.AT_MOST)
        assertEquals("Próximo", texto(d.window!!.decorView, "róximo")!!.text.toString())
        repeat(6) { texto(d.window!!.decorView, "róximo")!!.performClick(); esperar(100) }
        foto(d.window!!.decorView, "longo$sufixo", 720, 940, View.MeasureSpec.AT_MOST)
        repeat(2) { texto(d.window!!.decorView, "róximo")!!.performClick(); esperar(100) }
        foto(d.window!!.decorView, "semnumero$sufixo", 720, 940, View.MeasureSpec.AT_MOST)
        texto(d.window!!.decorView, "002")!!.performClick(); esperar(100)
        foto(d.window!!.decorView, "com002$sufixo", 720, 940, View.MeasureSpec.AT_MOST)
        assertTrue(texto(d.window!!.decorView, "Vai ficar: 002 - Dicas") != null)
        // sem internet: o erro aparece e o que foi digitado continua
        achar<View>(d.window!!.decorView) { it is TextView && it.text.toString() == "Salvar" }!!.performClick()
        esperar(4000)
        foto(d.window!!.decorView, "erro$sufixo", 720, 940, View.MeasureSpec.AT_MOST)
        assertTrue(d.isShowing)
        assertTrue(texto(d.window!!.decorView, "Não consegui renomear") != null)
        assertTrue(texto(d.window!!.decorView, "Vai ficar: 002 - Dicas") != null)
        d.dismiss(); esperar(300)
    }

    @Test fun aTela() = roteiro("")
    @Test fun temaEscuro() { App.definirTema(app, App.TEMA_VIDRO_ESCURO); roteiro("-escuro") }
    @Test fun letraGrande() { RuntimeEnvironment.setFontScale(1.3f); roteiro("-grande") }
}
