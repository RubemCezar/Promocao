package com.rubem.promocao

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Preço da amazon.com.br pela SerpApi (1 busca por consulta). Só vale oferta nova com frete grátis, em qualquer prazo. */
object Amazon {
    private val produto = Regex("""/(?:dp|gp/product|gp/aw/d)/([A-Z0-9]{10})(?=[/?#]|$)""")
    private val usado = Regex("""\b(usad[oa]s?|semi-?nov[oa]s?|recondicionad[oa]s?|used|pre-owned|refurbished)\b""", RegexOption.IGNORE_CASE)
    private val gratis = Regex("""gr[aá]tis|free""", RegexOption.IGNORE_CASE)
    private val primeiroPedido = Regex("""primeir[oa]|first order""", RegexOption.IGNORE_CASE)
    private val minimo = Regex("""(?:acima de|a partir de|over)\s*R?\$\s*([\d.]*\d(?:,\d{1,2})?)""", RegexOption.IGNORE_CASE)

    data class Oferta(val preco: Double, val freteGratis: Boolean)

    /** Código do produto, só para link completo da amazon.com.br. */
    fun codigo(link: String): String? =
        if (Links.keepa(link) == null) null else produto.find(link)?.groupValues?.get(1)

    private fun textos(v: Any?): List<String> = when (v) {
        is String -> listOf(v)
        is JSONArray -> (0 until v.length()).flatMap { textos(v.opt(it)) }
        is JSONObject -> v.keys().asSequence().toList().flatMap { textos(v.opt(it)) }
        else -> emptyList()
    }

    /** Alguma das frases de entrega é grátis para quem compra só este item, sem ser promoção de primeiro pedido. */
    fun entregaGratis(frases: List<String>, preco: Double): Boolean = frases.any { frase ->
        // "Entrega GRÁTIS amanhã. Ou ... acima de R$ 49": cada alternativa vale por si.
        frase.split(Regex("""\s+(?=Ou\s)""")).any { parte ->
            gratis.containsMatchIn(parte) && !primeiroPedido.containsMatchIn(parte) &&
                minimo.findAll(parte).all { m -> preco >= (Links.lerValor(m.groupValues[1]) ?: Double.MAX_VALUE) - 0.001 }
        }
    }

    fun ofertas(json: String): List<Oferta> {
        val r = JSONObject(json)
        val principal = r.optJSONObject("product_results")
        val opcoes = r.opt("purchase_options") ?: principal?.opt("purchase_options")
        val nova = when (opcoes) {
            is JSONObject -> listOfNotNull(opcoes.optJSONObject("buy_new"))
            is JSONArray -> (0 until opcoes.length()).mapNotNull { opcoes.optJSONObject(it) }
                .filter { it.optString("type").let { t -> t.isEmpty() || t == "buy_new" } }
            else -> emptyList()
        }
        val outros = (r.optJSONArray("other_sellers") ?: principal?.optJSONArray("other_sellers"))
            ?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        // product_results traz título e descrição do produto: não serve para dizer se a oferta é usada.
        val candidatas = listOfNotNull(principal).map { it to emptyList<String>() } +
            nova.map { it to textos(it.opt("condition_note")) } +
            outros.map { it to textos(it) }
        return candidatas.mapNotNull { (o, condicao) ->
            val preco = o.optDouble("extracted_price")
            if (!(preco > 0) || !preco.isFinite() || condicao.any { usado.containsMatchIn(it) }) null
            else Oferta(preco, entregaGratis(textos(o.opt("delivery")), preco))
        }.distinct().sortedBy { it.preco }
    }

    /** A oferta mais barata com frete grátis, ou uma falha que diz o que veio na resposta. */
    fun escolher(json: String): Leitura {
        val todas = ofertas(json)
        val melhor = todas.firstOrNull { it.freteGratis }
        if (melhor != null) return Leitura.Ok(melhor.preco, null)
        return Leitura.Falha(
            if (todas.isEmpty()) "a SerpApi não trouxe preço deste produto"
            else "nenhuma oferta com frete grátis (a mais barata lida: ${Links.dinheiro(todas.first().preco)})"
        )
    }

    fun ler(c: Context, codigo: String): String =
        Serp.pedir(c, "/search.json?engine=amazon_product&amazon_domain=amazon.com.br&asin=$codigo&other_sellers=true&")
}
