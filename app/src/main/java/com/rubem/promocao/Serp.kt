package com.rubem.promocao

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/** Busca de ofertas pela SerpApi (Google Shopping), com a chave do próprio usuário. Cada consulta gasta a cota dele. */
object Serp {
    private const val BASE = "https://serpapi.invalid/busca?"
    private val usado = Regex("""\b(usado|seminovo|recondicionado)\b""", RegexOption.IGNORE_CASE)

    data class Achado(val id: String, val titulo: String, val loja: String, val preco: String, val token: String)
    data class Oferta(val loja: String, val total: Double, val comFrete: Boolean, val link: String)

    /** O que fica guardado no campo "link" de um produto achado pela busca (não muda o banco). */
    data class Item(
        val termo: String, val id: String, val titulo: String, val token: String,
        val loja: String = "", val comFrete: Boolean = false, val abrir: String = "",
    )

    class Erro(motivo: String) : Exception(motivo)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun eh(link: String) = link.startsWith(BASE)

    fun montar(i: Item): String = BASE + listOf(
        "q" to i.termo, "id" to i.id, "n" to i.titulo, "t" to i.token,
        "loja" to i.loja, "frete" to if (i.comFrete) "1" else "0", "abrir" to i.abrir,
    ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }

    fun item(link: String): Item? {
        if (!eh(link)) return null
        val m = link.removePrefix(BASE).split('&').associate {
            it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
        }
        return Item(
            m["q"].orEmpty(), m["id"].orEmpty(), m["n"].orEmpty(), m["t"].orEmpty(),
            m["loja"].orEmpty(), m["frete"] == "1", m["abrir"].orEmpty(),
        )
    }

    /** Endereço que o navegador abre: a loja mais barata, ou a busca no Google Shopping. */
    fun destino(link: String): String {
        val i = item(link) ?: return link
        return if (i.abrir.startsWith("https://") || i.abrir.startsWith("http://")) i.abrir
        else Links.buscas(i.termo).first().second
    }

    fun achados(json: String): List<Achado> {
        val lista = JSONObject(json).optJSONArray("shopping_results") ?: return emptyList()
        return (0 until lista.length()).mapNotNull { lista.optJSONObject(it) }.mapNotNull { o ->
            val token = o.optString("immersive_product_page_token")
            val titulo = o.optString("title")
            if (token.isEmpty() || titulo.isEmpty()) null
            else Achado(o.optString("product_id"), titulo, o.optString("source"), o.optString("price"), token)
        }
    }

    private val ligacao = setOf("de", "da", "do", "das", "dos", "e", "o", "a", "os", "as", "para", "com", "um", "uma")
    private val conjunto = setOf("kit", "combo")

    private fun palavras(t: String): List<String> =
        java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .map { if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }

    /** O título tem todas as palavras do termo (sem ligar para acento ou plural) e não é um kit que não foi pedido. */
    fun combina(titulo: String, termo: String): Boolean {
        val tem = palavras(titulo).toSet()
        val pedidas = palavras(termo).filter { it !in ligacao }
        return tem.containsAll(pedidas) && conjunto.none { it in tem && it !in pedidas }
    }

    /** Ofertas de produto novo, da mais barata para a mais cara, pelo total com frete quando informado. */
    fun ofertas(json: String): List<Oferta> {
        val lista = JSONObject(json).optJSONObject("product_results")?.optJSONArray("stores") ?: return emptyList()
        return (0 until lista.length()).mapNotNull { lista.optJSONObject(it) }.mapNotNull { o ->
            val detalhes = o.optJSONArray("details_and_offers")?.toString().orEmpty()
            if (usado.containsMatchIn(o.optString("title") + " " + detalhes)) return@mapNotNull null
            val temTotal = o.has("extracted_total")
            // Em oferta parcelada o "price" é o valor da parcela: sem o total, não dá para comparar.
            if (!temTotal && o.has("monthly_payment_duration")) return@mapNotNull null
            val valor = o.optDouble(if (temTotal) "extracted_total" else "extracted_price")
            if (!(valor > 0) || !valor.isFinite()) return@mapNotNull null
            Oferta(o.optString("name"), valor, o.has("shipping"), o.optString("link"))
        }.sortedBy { it.total }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("serpapi", Context.MODE_PRIVATE)
    private fun chave(c: Context) = prefs(c).getString("chave", "").orEmpty()
    fun temChave(c: Context) = chave(c).isNotEmpty()
    fun salvarChave(c: Context, chave: String) = prefs(c).edit().putString("chave", chave.trim()).apply()

    fun tentativa(c: Context, id: Long) = prefs(c).getLong("tentativa_$id", 0L)
    fun marcarTentativa(c: Context, id: Long) = prefs(c).edit().putLong("tentativa_$id", System.currentTimeMillis()).apply()

    /** Uma consulta por dia; a folga de 1 h cobre a variação do agendamento. */
    fun venceu(ultima: Long, agora: Long) = agora - ultima >= 23 * 3_600_000L

    fun buscar(c: Context, termo: String): List<Achado> =
        achados(pedir(c, "engine=google_shopping&google_domain=google.com.br&gl=br&hl=pt&q=${enc(termo.trim())}"))

    fun lojas(c: Context, token: String): List<Oferta> =
        ofertas(pedir(c, "engine=google_immersive_product&more_stores=true&page_token=${enc(token)}"))

    /** Tenta o código guardado (1 busca); se não servir mais, busca o produto de novo (mais 2). */
    fun atualizar(c: Context, i: Item): Pair<Item, Oferta> {
        var token = i.token
        var ofertas = try { lojas(c, token) } catch (e: Erro) { emptyList() }
        if (ofertas.isEmpty()) {
            val achados = buscar(c, i.termo)
            val mesmo = achados.firstOrNull { it.id.isNotEmpty() && it.id == i.id }
                ?: achados.firstOrNull { it.titulo == i.titulo }
                ?: throw Erro("o produto não apareceu mais na busca")
            token = mesmo.token
            ofertas = lojas(c, token)
        }
        val melhor = ofertas.firstOrNull() ?: throw Erro("a busca não trouxe oferta para este produto")
        return i.copy(token = token, loja = melhor.loja, comFrete = melhor.comFrete, abrir = melhor.link) to melhor
    }

    // A chave vai no endereço (exigência da SerpApi): nenhuma mensagem de erro pode incluir o endereço.
    private fun pedir(c: Context, consulta: String): String {
        if (!temChave(c)) throw Erro("falta configurar a chave da SerpApi")
        val status: Int
        val corpo: String
        try {
            val con = URL("https://serpapi.com/search.json?$consulta&api_key=${enc(chave(c))}").openConnection() as HttpURLConnection
            try {
                con.instanceFollowRedirects = false
                con.connectTimeout = 15000
                con.readTimeout = 45000
                status = con.responseCode
                corpo = if (status == 200) con.inputStream.use { it.readBytes().decodeToString() } else ""
            } finally {
                con.disconnect()
            }
        } catch (e: Exception) {
            throw Erro("sem resposta da SerpApi ou sem internet")
        }
        if (status == 401) throw Erro("a SerpApi recusou a chave")
        if (status == 429) throw Erro("acabaram as buscas da SerpApi por enquanto")
        if (status != 200 || !corpo.trimStart().startsWith("{")) throw Erro("a SerpApi recusou a consulta (erro $status)")
        return corpo
    }
}
