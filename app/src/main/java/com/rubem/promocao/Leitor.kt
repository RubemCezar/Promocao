package com.rubem.promocao

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL

sealed interface Leitura {
    data class Ok(val preco: Double, val titulo: String?) : Leitura
    /** [onde] é o endereço final em que a leitura parou, depois dos redirecionamentos. */
    data class Falha(val motivo: String, val onde: String? = null) : Leitura
}

/** Lê apenas dados de preço que a própria página publica em formato estruturado. Nunca adivinha pelo texto. */
object Leitor {
    fun ler(link: String): Leitura = try {
        baixar(link)
    } catch (e: Exception) {
        Leitura.Falha("sem resposta da loja ou sem internet")
    }

    /** Lê só o cabeçalho de redirecionamento; a página da Amazon não é baixada. */
    fun redirecionamento(link: String): String? = runCatching {
        val c = URL(link).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000
            c.readTimeout = 15000
            if (c.responseCode in 300..399) c.getHeaderField("Location") else null
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    private fun baixar(link: String): Leitura {
        var atual = link
        repeat(6) {
            if (Links.ehAmazon(atual)) return Leitura.Falha("Amazon é acompanhada pelo Keepa")
            val c = URL(atual).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 15000
                c.readTimeout = 15000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Promocao/0.1")
                c.setRequestProperty("Accept", "text/html")
                c.setRequestProperty("Accept-Language", "pt-BR")
                val codigo = c.responseCode
                if (codigo in 300..399) {
                    val destino = c.getHeaderField("Location") ?: return Leitura.Falha("redirecionamento inválido")
                    atual = URL(URL(atual), destino).toString()
                    if (!atual.startsWith("https://")) return Leitura.Falha("link sem conexão segura")
                } else {
                    if (codigo != 200) return Leitura.Falha("a loja recusou a leitura (erro $codigo)", atual)
                    val bytes = c.inputStream.use { entrada ->
                        val saida = java.io.ByteArrayOutputStream()
                        val bloco = ByteArray(16384)
                        while (saida.size() < 4_000_000) {
                            val n = entrada.read(bloco)
                            if (n < 0) break
                            saida.write(bloco, 0, n)
                        }
                        saida.toByteArray()
                    }
                    val charset = c.contentType?.substringAfter("charset=", "")?.substringBefore(';')?.trim()?.trim('"')
                    val doc = Jsoup.parse(bytes.inputStream(), charset?.ifEmpty { null }, atual)
                    val lido = interpretar(doc.outerHtml())
                    return if (lido is Leitura.Falha) lido.copy(onde = atual) else lido
                }
            } finally {
                c.disconnect()
            }
        }
        return Leitura.Falha("redirecionamentos demais")
    }

    fun interpretar(html: String): Leitura {
        val doc = Jsoup.parse(html)
        val titulo = doc.selectFirst("meta[property=og:title]")?.attr("content")?.ifBlank { null }
            ?: doc.title().ifBlank { null }

        // 1) JSON-LD: só o primeiro produto da página (os demais costumam ser "relacionados").
        for (script in doc.select("script[type=application/ld+json]")) {
            val produto = acharProduto(parse(script.data()) ?: continue) ?: continue
            val ofertas = lista(produto.opt("offers"))
            if (ofertas.isEmpty()) continue
            val disponiveis = ofertas.filterNot { esgotado(it.optString("availability")) }
            if (disponiveis.isEmpty()) return Leitura.Falha("produto indisponível")
            val precos = disponiveis
                .filter { it.optString("priceCurrency", "BRL").let { m -> m == "BRL" || m.isEmpty() } }
                .mapNotNull { numero(it.opt("price")) ?: numero(it.opt("lowPrice")) }
            val menor = precos.minOrNull() ?: continue
            return Leitura.Ok(menor, produto.optString("name").ifBlank { titulo })
        }

        // 2) Metadados de preço.
        val moeda = doc.selectFirst("meta[property=product:price:currency], meta[property=og:price:currency], [itemprop=priceCurrency]")
            ?.let { it.attr("content").ifEmpty { it.text() } }
        if (moeda != null && moeda != "BRL") return Leitura.Falha("preço não está em reais")
        val meta = doc.selectFirst("meta[property=product:price:amount], meta[property=og:price:amount]")?.attr("content")
            ?: doc.select("[itemprop=price][content]").map { it.attr("content") }.distinct().singleOrNull()
        val preco = numero(meta)
        return if (preco != null) Leitura.Ok(preco, titulo)
        else Leitura.Falha("a página não informa o preço de forma legível")
    }

    private fun parse(texto: String): Any? {
        val t = texto.trim()
        return runCatching { if (t.startsWith("[")) JSONArray(t) else JSONObject(t) }.getOrNull()
    }

    private fun acharProduto(no: Any): JSONObject? {
        when (no) {
            is JSONArray -> for (i in 0 until no.length()) acharProduto(no.get(i))?.let { return it }
            is JSONObject -> {
                val tipo = no.opt("@type")?.toString().orEmpty()
                if ("Product" in tipo && no.has("offers")) return no
                for (chave in listOf("@graph", "mainEntity", "hasVariant")) {
                    no.opt(chave)?.let { filho -> acharProduto(filho)?.let { return it } }
                }
            }
        }
        return null
    }

    private fun lista(o: Any?): List<JSONObject> = when (o) {
        is JSONArray -> (0 until o.length()).flatMap { lista(o.opt(it)) }
        is JSONObject -> if (!o.has("price") && !o.has("lowPrice") && o.has("offers")) lista(o.opt("offers")) else listOf(o)
        else -> emptyList()
    }

    private fun esgotado(s: String) =
        listOf("OutOfStock", "SoldOut", "Discontinued").any { s.endsWith(it) }

    /** Em dados estruturados o separador decimal é o ponto; vírgula só se a loja fugir do padrão. */
    private fun numero(o: Any?): Double? {
        val n = when (o) {
            is Number -> o.toDouble()
            is String -> if (',' in o) Links.lerValor(o) else o.trim().toDoubleOrNull()
            else -> null
        }
        return n?.takeIf { it > 0 && it.isFinite() }
    }
}
