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
    private val usado = Regex("""\b(usad[oa]s?|semi-?nov[oa]s?|recondicionad[oa]s?|used|pre-owned|refurbished)\b""", RegexOption.IGNORE_CASE)
    private val freteGratis = Regex("""(entrega|frete) gr[aá]tis.*(pedidos|compras|acima)""", RegexOption.IGNORE_CASE)

    /** Trocado só nos testes. */
    internal var servidor = "https://serpapi.com"

    data class Achado(val id: String, val titulo: String, val loja: String, val preco: String, val token: String)
    /** [frete] descreve o frete informado; [condicao] traz a regra de frete grátis da loja, se houver. */
    data class Oferta(
        val loja: String, val total: Double, val comFrete: Boolean, val link: String,
        val frete: String = "", val condicao: String = "",
    )
    data class Pagina(val ofertas: List<Oferta>, val proxima: String?)

    /** O que fica guardado no campo "link" de um produto achado pela busca (não muda o banco). */
    data class Item(
        val termo: String, val id: String, val titulo: String, val token: String,
        val loja: String = "", val comFrete: Boolean = false, val abrir: String = "", val paginas: Int = 1,
    )

    /** [gastou]: alguma busca da cota pode ter sido usada. [recusada]: a consulta em si não serve (código vencido). */
    class Erro(motivo: String, val gastou: Boolean = false, val recusada: Boolean = false) : Exception(motivo)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun eh(link: String) = link.startsWith(BASE)

    fun montar(i: Item): String = BASE + listOf(
        "q" to i.termo, "id" to i.id, "n" to i.titulo, "t" to i.token,
        "loja" to i.loja, "frete" to if (i.comFrete) "1" else "0", "abrir" to i.abrir,
        "pag" to i.paginas.toString(),
    ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }

    fun item(link: String): Item? {
        if (!eh(link)) return null
        val m = link.removePrefix(BASE).split('&').associate {
            it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
        }
        return Item(
            m["q"].orEmpty(), m["id"].orEmpty(), m["n"].orEmpty(), m["t"].orEmpty(),
            m["loja"].orEmpty(), m["frete"] == "1", m["abrir"].orEmpty(),
            m["pag"]?.toIntOrNull()?.coerceIn(1, 5) ?: 1,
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
            if (token.isEmpty() || titulo.isEmpty() || o.optString("second_hand_condition").isNotEmpty()) null
            else Achado(o.optString("product_id"), titulo, o.optString("source"), o.optString("price"), token)
        }
    }

    private val ligacao = setOf("de", "da", "do", "das", "dos", "e", "o", "a", "os", "as", "para", "com", "um", "uma")
    private val conjunto = setOf("kit", "combo")
    private val acessorio = setOf("capinha", "pelicula")
    private val acessorioNoInicio = acessorio + setOf("capa", "case")
    private val medida = Regex("""(\d)\s+(ml|l|litros?|g|kg|mg|gb|tb|cm|mm|m|w|v|pol)\b""")

    private fun palavras(t: String): List<String> =
        java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(medida, "$1$2")
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .map { if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }

    /** O título tem todas as palavras do termo (sem ligar para acento ou plural) e não é kit nem acessório que não foi pedido. */
    fun combina(titulo: String, termo: String): Boolean {
        val lista = palavras(titulo)
        val tem = lista.toSet()
        val pedidas = palavras(termo).filter { it !in ligacao }
        if (!tem.containsAll(pedidas)) return false
        if (conjunto.any { it in tem && it !in pedidas }) return false
        return pedidas.any { it in acessorioNoInicio } ||
            (lista.firstOrNull() !in acessorioNoInicio && acessorio.none { it in tem })
    }

    /** Ofertas de produto novo, da mais barata para a mais cara, pelo total com frete quando informado. */
    fun ofertas(json: String): List<Oferta> {
        val lista = JSONObject(json).optJSONObject("product_results")?.optJSONArray("stores") ?: return emptyList()
        return (0 until lista.length()).mapNotNull { lista.optJSONObject(it) }.mapNotNull { o ->
            val itens = o.optJSONArray("details_and_offers")?.let { d -> (0 until d.length()).map { d.optString(it) } }.orEmpty()
            if ((itens + o.optString("title")).any { usado.containsMatchIn(it) }) return@mapNotNull null
            val temTotal = o.has("extracted_total")
            // Em oferta parcelada o "price" é o valor da parcela: sem o total, não dá para comparar.
            if (!temTotal && o.has("monthly_payment_duration")) return@mapNotNull null
            val valor = o.optDouble(if (temTotal) "extracted_total" else "extracted_price")
            if (!(valor > 0) || !valor.isFinite()) return@mapNotNull null
            val entrega = o.optDouble("shipping_extracted")
            val frete = when {
                !o.has("shipping") -> "frete não informado"
                entrega > 0 -> "com frete de ${Links.dinheiro(entrega)}"
                Regex("gr[aá]tis|free", RegexOption.IGNORE_CASE).containsMatchIn(o.optString("shipping")) -> "frete grátis"
                else -> "com frete: ${o.optString("shipping").removePrefix("+").trim()}"
            }
            val condicao = itens.firstOrNull { freteGratis.containsMatchIn(it) }
            Oferta(o.optString("name"), valor, o.has("shipping"), o.optString("link"), frete, condicao.orEmpty())
        }.sortedBy { it.total }
    }

    fun pagina(json: String): Pagina = Pagina(
        ofertas(json),
        JSONObject(json).optJSONObject("product_results")?.optString("stores_next_page_token")?.ifEmpty { null },
    )

    /** Junta páginas de lojas sem repetir a mesma oferta. */
    fun juntar(a: List<Oferta>, b: List<Oferta>) = (a + b).distinctBy { it.loja to it.total }.sortedBy { it.total }

    private fun prefs(c: Context) = c.getSharedPreferences("serpapi", Context.MODE_PRIVATE)
    private fun chave(c: Context) = prefs(c).getString("chave", "").orEmpty()
    fun temChave(c: Context) = chave(c).isNotEmpty()
    fun salvarChave(c: Context, chave: String) = prefs(c).edit().putString("chave", chave.trim()).apply()

    fun tentativa(c: Context, id: Long) = prefs(c).getLong("tentativa_$id", 0L)
    fun marcarTentativa(c: Context, id: Long, quando: Long) = prefs(c).edit().putLong("tentativa_$id", quando).apply()
    fun esquecer(c: Context, id: Long) = prefs(c).edit().remove("tentativa_$id").apply()

    /** Uma consulta por dia; a folga de 1 h cobre a variação do agendamento. Relógio atrasado não trava a checagem. */
    fun venceu(ultima: Long, agora: Long) = agora < ultima || agora - ultima >= 23 * 3_600_000L

    /** Buscas que restam no mês. Consulta gratuita; nulo se não der para saber. */
    fun restantes(c: Context): Int? = try {
        JSONObject(pedir(c, "/account.json?")).optInt("total_searches_left", -1).takeIf { it >= 0 }
    } catch (e: Erro) {
        null
    }

    fun buscar(c: Context, termo: String): List<Achado> =
        achados(pedir(c, "/search.json?engine=google_shopping&google_domain=google.com.br&gl=br&hl=pt&q=${enc(termo.trim())}&"))

    fun lojas(c: Context, token: String, proxima: String? = null): Pagina = pagina(
        pedir(
            c,
            "/search.json?engine=google_immersive_product&more_stores=true&page_token=${enc(token)}&" +
                if (proxima == null) "" else "next_page_token=${enc(proxima)}&",
        )
    )

    /** Tenta o código guardado (1 busca por página); se não servir mais, busca o produto de novo. */
    fun atualizar(c: Context, i: Item): Pair<Item, Oferta> {
        var gastou = false
        try {
            var token = i.token
            var id = i.id
            var pagina = try {
                lojas(c, token).also { gastou = true }
            } catch (e: Erro) {
                // Chave, cota ou rede com problema: uma nova busca só daria o mesmo erro.
                if (!e.recusada) throw e
                Pagina(emptyList(), null)
            }
            if (pagina.ofertas.isEmpty()) {
                val achados = buscar(c, i.termo)
                gastou = true
                val mesmo = achados.firstOrNull { it.id.isNotEmpty() && it.id == i.id }
                    ?: achados.firstOrNull { it.titulo == i.titulo }
                    ?: throw Erro("o produto não apareceu mais na busca")
                token = mesmo.token
                id = mesmo.id
                pagina = lojas(c, token)
            }
            var ofertas = pagina.ofertas
            var proxima = pagina.proxima
            for (n in 2..i.paginas) {
                // Falha aqui interrompe tudo: comparar com menos lojas faria o preço "subir" e depois avisar queda falsa.
                val outra = lojas(c, token, proxima ?: break)
                ofertas = juntar(ofertas, outra.ofertas)
                proxima = outra.proxima
            }
            val melhor = ofertas.firstOrNull() ?: throw Erro("a busca não trouxe oferta para este produto")
            return i.copy(id = id, token = token, loja = melhor.loja, comFrete = melhor.comFrete, abrir = melhor.link) to melhor
        } catch (e: Erro) {
            throw if (gastou && !e.gastou) Erro(e.message.orEmpty(), gastou = true) else e
        }
    }

    // A chave vai no endereço (exigência da SerpApi): nenhuma mensagem de erro pode incluir o endereço.
    internal fun pedir(c: Context, consulta: String): String {
        if (!temChave(c)) throw Erro("falta configurar a chave da SerpApi")
        var enviado = false
        val status: Int
        val corpo: String
        try {
            val con = URL("$servidor${consulta}api_key=${enc(chave(c))}").openConnection() as HttpURLConnection
            try {
                con.instanceFollowRedirects = false
                con.connectTimeout = 15000
                con.readTimeout = 45000
                con.connect()
                enviado = true
                status = con.responseCode
                corpo = if (status == 200) con.inputStream.use { it.readBytes().decodeToString() } else ""
            } finally {
                con.disconnect()
            }
        } catch (e: Exception) {
            throw Erro("sem resposta da SerpApi ou sem internet", gastou = enviado)
        }
        // A SerpApi só cobra busca concluída; resposta de erro não gasta.
        if (status == 401 || status == 403) throw Erro("a SerpApi recusou a chave")
        if (status == 429) throw Erro("acabaram as buscas da SerpApi por enquanto")
        if (status != 200) throw Erro("a SerpApi recusou a consulta (erro $status)", recusada = status in 400..499)
        if (runCatching { JSONObject(corpo) }.isFailure) throw Erro("a SerpApi respondeu num formato inesperado", gastou = true)
        return corpo
    }
}
