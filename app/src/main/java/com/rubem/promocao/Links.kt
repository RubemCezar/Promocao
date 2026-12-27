package com.rubem.promocao

import java.net.URI
import java.text.NumberFormat
import java.util.Locale

object Links {
    private val url = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val asin = Regex("""/(?:dp|gp/product|gp/aw/d)/([A-Z0-9]{10})(?=[/?#]|$)""")

    /** Primeiro link encontrado num texto compartilhado, sempre em https. */
    fun extrair(texto: String): String? {
        var t = url.find(texto)?.value ?: return null
        // Pontuação da frase colada no fim do link; parêntese só sai se não fizer par.
        while (t.last() in ".,;:!?\"'»>]" || (t.last() == ')' && '(' !in t)) t = t.dropLast(1)
        return "https://" + t.substringAfter("://")
    }

    private fun host(link: String): String =
        runCatching { URI(link).host.orEmpty().lowercase() }.getOrDefault("")

    fun ehAmazon(link: String): Boolean {
        val h = host(link)
        return h == "a.co" || h == "amzn.to" || h == "amzn.com" ||
            Regex("""(^|\.)amazon\.(com\.br|com)$""").containsMatchIn(h)
    }

    fun ehCurto(link: String): Boolean = host(link).let { it == "a.co" || it == "amzn.to" }

    /**
     * Segue os redirecionamentos de um link curto até achar o código do produto na amazon.com.br.
     * [destino] devolve o próximo endereço, ou nulo se não houver. Só links da Amazon são visitados.
     */
    fun expandir(link: String, destino: (String) -> String?): String? {
        var atual = link
        repeat(5) {
            val proximo = destino(atual)?.replaceFirst("http://", "https://") ?: return null
            atual = runCatching { URI(atual).resolve(proximo).toString() }.getOrNull() ?: return null
            if (!atual.startsWith("https://") || !ehAmazon(atual)) return null
            val codigo = asin.find(atual)?.groupValues?.get(1)
            if (codigo != null && host(atual).endsWith("amazon.com.br")) return "https://www.amazon.com.br/dp/$codigo"
        }
        return null
    }

    /** Página do produto no Keepa (12 = amazon.com.br). Nulo se o link não for da Amazon BR completo. */
    fun keepa(link: String): String? {
        if (!host(link).endsWith("amazon.com.br")) return null
        val codigo = asin.find(link)?.groupValues?.get(1) ?: return null
        return "https://keepa.com/#!product/12-$codigo"
    }

    /** Aceita "1.299,90", "1299,90", "1299.90" e "R$ 50". */
    fun lerValor(texto: String): Double? {
        var t = texto.replace("R$", "").filterNot { it.isWhitespace() }
        if (',' in t) t = t.replace(".", "").replace(',', '.')
        else if (Regex("""\d{1,3}(\.\d{3})+""").matches(t)) t = t.replace(".", "")
        return t.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }
    }

    private const val PAROU = "\nParou em: "

    /** Guarda o endereço junto do motivo, no mesmo campo, para não mudar o banco. */
    fun erroComEndereco(motivo: String, onde: String?): String =
        if (onde == null) motivo else motivo + PAROU + onde

    fun motivo(erro: String): String = erro.substringBefore(PAROU)

    fun endereco(erro: String): String? = erro.substringAfter(PAROU, "").ifEmpty { null }

    /** Páginas de busca, abertas no navegador. O app não lê os resultados. */
    fun buscas(termo: String): List<Pair<String, String>> {
        val q = java.net.URLEncoder.encode(termo.trim(), "UTF-8")
        return listOf(
            "Google Shopping" to "https://www.google.com/search?tbm=shop&q=$q",
            "Buscapé" to "https://www.buscape.com.br/search?q=$q",
            "Zoom" to "https://www.zoom.com.br/search?q=$q",
        )
    }

    /** Sem alvo (0), avisa em qualquer queda desde a última leitura; com alvo, ao chegar nele ou cair mais. */
    fun deveAvisar(preco: Double, alvo: Double, ultimo: Double?, avisado: Double?): Boolean =
        if (alvo <= 0) ultimo != null && preco < ultimo - 0.001
        else preco <= alvo + 0.001 && (avisado == null || preco < avisado - 0.001)

    fun dinheiro(v: Double): String =
        NumberFormat.getCurrencyInstance(Locale("pt", "BR")).format(v)
}
