package com.rubem.promocao

import org.junit.Assert.*
import org.junit.Test

class LeitorTest {
    private fun ld(json: String) = "<html><head><title>T</title><script type=\"application/ld+json\">$json</script></head></html>"
    private fun preco(html: String) = (Leitor.interpretar(html) as? Leitura.Ok)?.preco

    @Test fun jsonLdSimples() = assertEquals(1299.9, preco(ld("""{"@type":"Product","name":"X","offers":{"@type":"Offer","price":"1299.90","priceCurrency":"BRL"}}"""))!!, 0.001)
    @Test fun graphEMenorOferta() = assertEquals(10.0, preco(ld("""{"@graph":[{"@type":"Product","offers":{"@type":"AggregateOffer","offers":[{"price":12},{"price":10},{"price":5,"availability":"https://schema.org/OutOfStock"}]}}]}"""))!!, 0.001)
    @Test fun ignoraRelacionados() = assertEquals(50.0, preco(ld("""[{"@type":"Product","offers":{"price":50}},{"@type":"Product","offers":{"price":3}}]"""))!!, 0.001)
    @Test fun esgotadoFalha() = assertNull(preco(ld("""{"@type":"Product","offers":{"price":10,"availability":"http://schema.org/OutOfStock"}}""")))
    @Test fun meta() = assertEquals(89.9, preco("""<meta property="product:price:amount" content="89.90">""")!!, 0.001)
    @Test fun dolarFalha() = assertNull(preco("""<meta property="product:price:currency" content="USD"><meta property="product:price:amount" content="9">"""))
    @Test fun naoAdivinhaPeloTexto() = assertNull(preco("<body>Por apenas R$ 9,90</body>"))
    @Test fun variosItempropFalham() = assertNull(preco("""<i itemprop="price" content="1"></i><i itemprop="price" content="2"></i>"""))

    @Test fun enderecoNoErro() {
        val e = Links.erroComEndereco("sem preço", "https://loja.com/p?a=1")
        assertEquals("sem preço", Links.motivo(e))
        assertEquals("https://loja.com/p?a=1", Links.endereco(e))
        assertNull(Links.endereco(Links.erroComEndereco("sem preço", null)))
    }

    @Test fun enderecosDeBusca() {
        val paginas = Links.buscas("  puxa conversa & café ").map { it.second }
        assertEquals(3, paginas.size)
        assertTrue(paginas.all { it.startsWith("https://") && it.endsWith("q=puxa+conversa+%26+caf%C3%A9") })
    }

    @Test fun valores() {
        assertEquals(1299.9, Links.lerValor("R$ 1.299,90")!!, 0.001)
        assertEquals(1299.0, Links.lerValor("1.299")!!, 0.001)
        assertEquals(12.5, Links.lerValor("12.5")!!, 0.001)
        assertNull(Links.lerValor("abc"))
    }

    @Test fun linkCurto() {
        val passos = mapOf(
            "https://a.co/d/abc" to "https://www.amazon.com.br/dp/B0ABCDEFGH?ref=x",
            "https://amzn.to/1" to "https://a.co/d/abc",
            "https://a.co/d/fora" to "https://golpe.com/dp/B0ABCDEFGH",
        )
        val certo = "https://www.amazon.com.br/dp/B0ABCDEFGH"
        assertEquals(certo, Links.expandir("https://a.co/d/abc", passos::get))
        assertEquals(certo, Links.expandir("https://amzn.to/1", passos::get))
        assertNull(Links.expandir("https://a.co/d/fora", passos::get))
        assertNull(Links.expandir("https://a.co/d/nada", passos::get))
    }

    @Test fun quandoAvisar() {
        assertTrue(Links.deveAvisar(90.0, 0.0, 100.0, null))
        assertFalse(Links.deveAvisar(90.0, 0.0, null, null))
        assertFalse(Links.deveAvisar(100.0, 0.0, 100.0, null))
        assertTrue(Links.deveAvisar(80.0, 80.0, 100.0, null))
        assertFalse(Links.deveAvisar(90.0, 80.0, 100.0, null))
        assertFalse(Links.deveAvisar(80.0, 80.0, 80.0, 80.0))
    }

    @Test fun links() {
        assertEquals("https://keepa.com/#!product/12-B0ABCDEFGH", Links.keepa("https://www.amazon.com.br/Nome/dp/B0ABCDEFGH/ref=x"))
        assertNull(Links.keepa("https://a.co/d/abc"))
        assertTrue(Links.ehAmazon("https://a.co/d/abc"))
        assertFalse(Links.ehAmazon("https://naoamazon.com.br/dp/B0ABCDEFGH"))
        assertEquals("https://loja.com/p", Links.extrair("Olha isso http://loja.com/p"))
    }
}
