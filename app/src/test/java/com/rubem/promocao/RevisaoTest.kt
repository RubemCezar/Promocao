package com.rubem.promocao

import org.junit.Assert.*
import org.junit.Test

/** Falhas achadas na revisão de 26/12/2026. */
class RevisaoTest {
    private fun ld(vararg json: String) = json.joinToString("") { "<script type=\"application/ld+json\">$it</script>" }
    private fun preco(html: String) = (Leitor.interpretar(html) as? Leitura.Ok)?.preco
    private fun loja(extra: String) = """{"product_results":{"stores":[{"name":"L","extracted_price":10,$extra}]}}"""

    @Test fun usadoEmQualquerForma() {
        for (t in listOf("Usado", "Livros usados", "Peça usada", "Seminovos", "Recondicionada", "Used", "Refurbished"))
            assertTrue(t, Serp.ofertas(loja(""""details_and_offers":["$t"]""")).isEmpty())
        assertEquals(1, Serp.ofertas(loja(""""title":"Mousepad"""")).size)
    }

    @Test fun freteSoEhGratisQuandoALojaDiz() {
        fun frete(extra: String) = Serp.ofertas(loja(extra)).single().frete
        assertEquals("frete grátis", frete(""""shipping":"Grátis""""))
        assertEquals("com frete: R$ 4,30", frete(""""shipping":"+ R$ 4,30""""))
        assertEquals("frete não informado", frete(""""title":"x""""))
        assertEquals("Entrega grátis para pedidos de R$ 99 ou mais",
            Serp.ofertas(loja(""""details_and_offers":["Em estoque","Entrega grátis para pedidos de R$ 99 ou mais"]""")).single().condicao)
    }

    @Test fun naoUsaPrecoDeRelacionado() {
        assertNull(preco(ld(
            """{"@type":"Product","name":"Certo","offers":{"price":0}}""",
            """{"@type":"Product","name":"Relacionado","offers":{"price":9}}""")))
        assertNull(preco(ld(
            """{"@type":"Product","name":"Certo"}""",
            """{"@type":"Product","name":"Relacionado","offers":{"price":9}}""")))
        assertEquals(20.0, preco(ld(
            """{"@type":"Product","name":"Certo"}""",
            """{"@type":"Product","name":"Certo","offers":{"price":20}}"""))!!, 0.001)
    }

    @Test fun paginaDaMatrix() = assertEquals(54.0, preco(ld(
        """{"@type":"Organization","name":"Matrix Editora"}""",
        """{"@type":"WebPage","name":"x","mainEntity":{"@type":"Product","name":"Puxa conversa Direito","offers":{"@type":"Offer","price":"54","priceCurrency":"BRL"}}}""",
        """{"@type":"Product","name":"Puxa conversa História","offers":{"price":"40","priceCurrency":"BRL"}}"""))!!, 0.001)

    @Test fun precoEmPriceSpecification() = assertEquals(79.9, preco(ld(
        """{"@type":"Product","name":"X","offers":[{"@type":"Offer","priceSpecification":[
          {"@type":"UnitPriceSpecification","price":"79.90","priceCurrency":"BRL"},
          {"@type":"UnitPriceSpecification","price":"70.00","priceCurrency":"BRL","priceType":"https://schema.org/ListPrice"}]}]}"""))!!, 0.001)

    @Test fun variantesEsgotadasNaoEscondemAsOutras() = assertEquals(30.0, preco(ld(
        """{"@type":"ProductGroup","name":"X","hasVariant":[
          {"@type":"Product","name":"X P","offers":{"price":25,"availability":"https://schema.org/OutOfStock"}},
          {"@type":"Product","name":"X M","offers":{"price":30,"availability":"https://schema.org/InStock"}}]}"""))!!, 0.001)

    @Test fun precoAmbiguoFalha() = assertNull(preco(ld("""{"@type":"Product","offers":{"price":"1.299"}}""")))

    @Test fun linkComPontuacao() {
        assertEquals("https://loja.com/p", Links.extrair("Veja https://loja.com/p."))
        assertEquals("https://loja.com/p", Links.extrair("(https://loja.com/p)"))
        assertEquals("https://loja.com/p_(azul)", Links.extrair("https://loja.com/p_(azul)"))
        assertEquals("https://loja.com/P", Links.extrair("HTTPS://loja.com/P"))
    }

    @Test fun medidaComOuSemEspaco() {
        assertTrue(Serp.combina("Shampoo Kérastase 250 ml", "kerastase 250ml"))
        assertTrue(Serp.combina("SSD 1TB", "ssd 1 tb"))
        assertFalse(Serp.combina("Shampoo Kérastase 100 ml", "kerastase 250ml"))
    }

    @Test fun acessorioNaoPedido() {
        assertFalse(Serp.combina("Capa para iPhone 15 Transparente", "iphone 15"))
        assertFalse(Serp.combina("Película de Vidro iPhone 15", "iphone 15"))
        assertTrue(Serp.combina("Capa iPhone 15", "capa iphone 15"))
        assertTrue(Serp.combina("Puxa Conversa Direito - Matrix - Capa Mole", "puxa conversa direito"))
    }
}
