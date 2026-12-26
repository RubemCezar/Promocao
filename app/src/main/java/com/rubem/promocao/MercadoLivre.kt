package com.rubem.promocao

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/** Preço pela API oficial, com o aplicativo de desenvolvedor do próprio usuário. A página da loja não é baixada. */
object MercadoLivre {
    private val produto = Regex("""/p/(MLB\d+)(?![0-9A-Za-z])""")

    private fun host(link: String): String =
        runCatching { URI(link).host.orEmpty().lowercase() }.getOrDefault("")

    fun eh(link: String): Boolean {
        val h = host(link)
        return h == "meli.la" || Regex("""(^|\.)mercadolivre\.com(\.br)?$""").containsMatchIn(h)
    }

    fun limpo(codigo: String) = "https://www.mercadolivre.com.br/p/$codigo"

    /** Código de catálogo no endereço, mesmo quando vem codificado dentro de um parâmetro. */
    fun codigo(link: String): String? {
        if (!eh(link)) return null
        var t = link
        repeat(3) {
            produto.find(t)?.let { return it.groupValues[1] }
            t = runCatching { URLDecoder.decode(t, "UTF-8") }.getOrDefault(t)
        }
        return null
    }

    /** Segue só os redirecionamentos, dentro do Mercado Livre, até o endereço mostrar o código. */
    fun resolver(link: String, destino: (String) -> String?): String? {
        var atual = link
        repeat(6) {
            codigo(atual)?.let { return it }
            val proximo = destino(atual)?.replaceFirst("http://", "https://") ?: return null
            atual = runCatching { URI(atual).resolve(proximo).toString() }.getOrNull() ?: return null
            if (!atual.startsWith("https://") || !eh(atual)) return null
        }
        return codigo(atual)
    }

    /** Menor preço em reais entre as ofertas de produto novo. */
    fun menorPreco(json: String): Double? {
        val lista = runCatching { JSONObject(json).getJSONArray("results") }.getOrNull() ?: return null
        return (0 until lista.length())
            .mapNotNull { lista.optJSONObject(it) }
            .filter { it.optString("currency_id") == "BRL" && it.optString("condition", "new") == "new" }
            .map { it.optDouble("price") }
            .filter { it > 0 && it.isFinite() }
            .minOrNull()
    }

    private fun prefs(c: Context) = c.getSharedPreferences("mercadolivre", Context.MODE_PRIVATE)
    fun id(c: Context): String = prefs(c).getString("id", "").orEmpty()
    fun temChave(c: Context): Boolean = id(c).isNotEmpty() && !prefs(c).getString("chave", "").isNullOrEmpty()
    fun salvar(c: Context, id: String, chave: String) {
        val e = prefs(c).edit().putString("id", id.trim())
        if (chave.isNotBlank()) e.putString("chave", chave.trim())
        e.apply()
    }

    fun ler(c: Context, codigo: String): Leitura = try {
        if (!temChave(c)) {
            Leitura.Falha("falta configurar a chave do Mercado Livre")
        } else {
            fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
            val corpo = "grant_type=client_credentials&client_id=${enc(id(c))}" +
                "&client_secret=${enc(prefs(c).getString("chave", "").orEmpty())}"
            val (s1, r1) = pedir("https://api.mercadolibre.com/oauth/token", corpo = corpo)
            val token = if (s1 == 200) JSONObject(r1).optString("access_token") else ""
            if (token.isEmpty()) {
                Leitura.Falha("o Mercado Livre recusou a chave (erro $s1)")
            } else {
                val (s2, r2) = pedir("https://api.mercadolibre.com/products/$codigo/items", token = token)
                if (s2 != 200) Leitura.Falha("a API do Mercado Livre recusou a consulta (erro $s2)")
                else menorPreco(r2)?.let { Leitura.Ok(it, null) }
                    ?: Leitura.Falha("a API não trouxe oferta para este produto")
            }
        }
    } catch (e: Exception) {
        Leitura.Falha("sem resposta do Mercado Livre ou sem internet")
    }

    private fun pedir(url: String, corpo: String? = null, token: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000
            c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (corpo != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(corpo.toByteArray()) }
            }
            val s = c.responseCode
            return s to if (s == 200) c.inputStream.use { it.readBytes().decodeToString() } else ""
        } finally {
            c.disconnect()
        }
    }
}
