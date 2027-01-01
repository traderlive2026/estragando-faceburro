package br.com.estragando.app

import android.content.Context
import android.content.SharedPreferences
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Tempo de uso para o painel do dono. Vai para lá só isto: o @ que a pessoa escreveu, um número
 * sorteado para o aparelho, a rede (Estragando ou Faceburro), os segundos e quantas vezes abriu.
 * Nada das páginas (senha, conversas, o que foi visto) passa por aqui.
 */
object Uso {
    private lateinit var p: SharedPreferences
    @Volatile private var enviando = false
    private val REDES = listOf("e", "f", "x", "y")

    fun abrir(c: Context) {
        p = c.applicationContext.getSharedPreferences("uso", 0)
        if (p.getString("aparelho", null) == null) p.edit().putString("aparelho", UUID.randomUUID().toString()).apply()
    }

    var arroba: String?
        get() = p.getString("arroba", null)
        set(v) { p.edit().putString("arroba", v).apply() }

    fun valido(s: String) = Regex("[a-z0-9._]{1,30}").matches(s)

    @Synchronized
    fun somar(rede: String, segundos: Long, abertura: Boolean) {
        p.edit().putLong("s_$rede", p.getLong("s_$rede", 0) + segundos)
            .putInt("n_$rede", p.getInt("n_$rede", 0) + if (abertura) 1 else 0).apply()
    }

    @Synchronized
    private fun descontar(rede: String, segundos: Long, vezes: Int) {
        p.edit().putLong("s_$rede", maxOf(0, p.getLong("s_$rede", 0) - segundos))
            .putInt("n_$rede", maxOf(0, p.getInt("n_$rede", 0) - vezes)).apply()
    }

    /** Manda o que está guardado; o que não chegar fica para a próxima vez. */
    fun enviar() {
        val quem = arroba ?: return
        if (BuildConfig.PAINEL.isEmpty() || enviando) return
        enviando = true
        Thread {
            try {
                for (rede in REDES) {
                    val s = p.getLong("s_$rede", 0); val n = p.getInt("n_$rede", 0)
                    if (s <= 0 && n <= 0) continue
                    val corpo = """{"a":"${p.getString("aparelho", "")}","u":"$quem","r":"$rede","s":$s,"n":$n}"""
                    val h = URL("${BuildConfig.PAINEL}/api/uso").openConnection() as HttpURLConnection
                    try {
                        h.requestMethod = "POST"; h.doOutput = true; h.connectTimeout = 8000; h.readTimeout = 10000
                        h.setRequestProperty("Content-Type", "application/json")
                        h.setRequestProperty("X-App", "estragando/${BuildConfig.VERSION_NAME}")
                        h.outputStream.use { it.write(corpo.toByteArray()) }
                        if (h.responseCode == 200) descontar(rede, s, n)
                    } finally { h.disconnect() }
                }
            } catch (_: Exception) {
            } finally { enviando = false }
        }.start()
    }
}
