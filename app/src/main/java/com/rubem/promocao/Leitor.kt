package com.rubem.promocao

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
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
                        ?.takeIf { runCatching { java.nio.charset.Charset.isSupported(it) }.getOrDefault(false) }
                    val lido = interpretar(Jsoup.parse(bytes.inputStream(), charset, atual))
                    return if (lido is Leitura.Falha) lido.copy(onde = atual) else lido
                }
            } finally {
                c.disconnect()
            }
        }
        return Leitura.Falha("redirecionamentos demais")
    }

    fun interpretar(html: String): Leitura = interpretar(Jsoup.parse(html))

    private fun interpretar(doc: Document): Leitura {
        val titulo = doc.selectFirst("meta[property=og:title]")?.attr("content")?.ifBlank { null }
            ?: doc.title().ifBlank { null }

        // 1) JSON-LD: só o primeiro produto da página (os demais costumam ser "relacionados").
        // Se ele se repetir em outro bloco com o mesmo nome, o outro bloco também vale.
        val produtos = doc.select("script[type=application/ld+json]")
            .mapNotNull { parse(it.data()) }.flatMap { acharProdutos(it) }
        val nome = produtos.firstOrNull()?.let { texto(it, "name") }.orEmpty()
        val mesmos = produtos.filterIndexed { i, p -> i == 0 || (nome.isNotEmpty() && texto(p, "name").equals(nome, true)) }
        val ofertas = mesmos.map { ofertasDe(it) }.firstOrNull { it.isNotEmpty() }.orEmpty()
        if (ofertas.isNotEmpty()) {
            val disponiveis = ofertas.filterNot { esgotado(texto(it, "availability")) }
            if (disponiveis.isEmpty()) return Leitura.Falha("produto indisponível")
            val emReais = disponiveis.filter { moeda(it).let { m -> m.isEmpty() || m.equals("BRL", true) } }
            if (emReais.isEmpty()) return Leitura.Falha("preço não está em reais")
            emReais.mapNotNull { precoDe(it) }.minOrNull()
                ?.let { return Leitura.Ok(it, nome.ifEmpty { titulo }) }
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

    private fun acharProdutos(no: Any): List<JSONObject> = when (no) {
        is JSONArray -> (0 until no.length()).mapNotNull { no.opt(it) }.flatMap { acharProdutos(it) }
        is JSONObject ->
            if ("Product" in no.opt("@type")?.toString().orEmpty()) listOf(no)
            else listOf("@graph", "mainEntity").mapNotNull { no.opt(it) }.flatMap { acharProdutos(it) }
        else -> emptyList()
    }

    /** Ofertas do produto ou, num grupo de variações (tamanho, cor), as de todas as variações. */
    private fun ofertasDe(p: JSONObject): List<JSONObject> =
        lista(p.opt("offers")).ifEmpty { lista(p.opt("hasVariant")) } // lista() já desce até as ofertas
            .filter { it.has("price") || it.has("lowPrice") || it.has("priceSpecification") || it.has("availability") }

    /** Preço detalhado que algumas lojas usam no lugar de "price"; sem o preço "de" (riscado) e o por unidade. */
    private fun especificacoes(oferta: JSONObject) = lista(oferta.opt("priceSpecification")).filter {
        val tipo = texto(it, "priceType")
        listOf("ListPrice", "StrikethroughPrice", "SRP", "MSRP").none { t -> tipo.endsWith(t) } && !it.has("referenceQuantity")
    }

    private fun precoDe(oferta: JSONObject): Double? = numero(oferta.opt("price")) ?: numero(oferta.opt("lowPrice"))
        ?: especificacoes(oferta).mapNotNull { numero(it.opt("price")) }.minOrNull()

    private fun moeda(oferta: JSONObject): String = texto(oferta, "priceCurrency")
        .ifEmpty { especificacoes(oferta).map { texto(it, "priceCurrency") }.firstOrNull { it.isNotEmpty() }.orEmpty() }

    private fun texto(o: JSONObject, campo: String): String = if (o.isNull(campo)) "" else o.optString(campo).trim()

    private fun lista(o: Any?): List<JSONObject> = when (o) {
        is JSONArray -> (0 until o.length()).flatMap { lista(o.opt(it)) }
        is JSONObject -> if (!o.has("price") && !o.has("lowPrice") && o.has("offers")) lista(o.opt("offers")) else listOf(o)
        else -> emptyList()
    }

    private fun esgotado(s: String) =
        listOf("OutOfStock", "SoldOut", "Discontinued").any { s.endsWith(it, ignoreCase = true) }

    /** Em dados estruturados o separador decimal é o ponto; vírgula só se a loja fugir do padrão. */
    private fun numero(o: Any?): Double? {
        // "1.299" tanto pode ser mil e tantos quanto um e pouco: melhor falhar do que avisar errado.
        if (Regex("""\d{1,3}\.\d{3}""").matches(o?.toString()?.trim().orEmpty())) return null
        val n = when (o) {
            is Number -> o.toDouble()
            is String -> if (',' in o) Links.lerValor(o) else o.trim().toDoubleOrNull()
            else -> null
        }
        return n?.takeIf { it > 0 && it.isFinite() }
    }
}
