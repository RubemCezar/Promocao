package com.rubem.promocao

import org.junit.Assert.*
import org.junit.Test

class SerpTest {
    @Test fun ofertasPeloTotal() {
        val json = """{"product_results":{"stores":[
          {"name":"Parcelado","price":"R$ 4,39","extracted_price":4.39,"monthly_payment_duration":12,"extracted_total":44.56,"shipping":"Grátis","link":"https://a"},
          {"name":"SemTotal","extracted_price":10.2,"monthly_payment_duration":6},
          {"name":"Barata","extracted_price":37.8,"extracted_total":37.8,"shipping":"Grátis"},
          {"name":"Usada","extracted_total":20.0,"details_and_offers":["Usado"]},
          {"name":"SemFrete","extracted_price":38.07}
        ]}}"""
        val o = Serp.ofertas(json)
        assertEquals(listOf("Barata", "SemFrete", "Parcelado"), o.map { it.loja })
        assertFalse(o[1].comFrete)
    }

    @Test fun achadosExigemCodigo() {
        val json = """{"shopping_results":[{"title":"A","product_id":"1","source":"L","price":"R$ 1","immersive_product_page_token":"tk"},{"title":"B"}]}"""
        assertEquals(listOf("A"), Serp.achados(json).map { it.titulo })
        assertTrue(Serp.achados("""{"error":"nada"}""").isEmpty())
    }

    @Test fun itemVaiEVolta() {
        val i = Serp.Item("puxa conversa & direito", "9", "Título = x", "abc+/=", "Loja", true, "https://loja/p?a=1&b=2")
        val link = Serp.montar(i)
        assertEquals(link, Links.extrair(link))
        assertEquals(i, Serp.item(link))
        assertEquals("https://loja/p?a=1&b=2", Serp.destino(link))
        assertFalse(Links.ehAmazon(link))
        assertFalse(MercadoLivre.eh(link))
    }

    @Test fun soOQueFoiPedido() {
        val t = "puxa conversa direito"
        assertTrue(Serp.combina("Puxa Conversa Direito: 100 Perguntas", t))
        assertFalse(Serp.combina("Puxa Conversa Política", t))
        assertFalse(Serp.combina("Conversas sobre Direitos 3", t))
        assertFalse(Serp.combina("Livro Kit Puxa Conversa Direito e Casal", t))
        assertTrue(Serp.combina("Kit Puxa Conversa Direito", "kit puxa conversa direito"))
        assertTrue(Serp.combina("Sérum Kérastase Elixir", "serum de kerastase"))
    }

    @Test fun umaConsultaPorDia() {
        assertFalse(Serp.venceu(1_000_000, 1_000_000 + 6 * 3_600_000L))
        assertTrue(Serp.venceu(1_000_000, 1_000_000 + 24 * 3_600_000L))
    }
}
