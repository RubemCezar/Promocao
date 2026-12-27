package com.rubem.promocao

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AmazonTest {
    // Frases copiadas da página que o usuário fotografou (27/12).
    private val rapida = "Entrega GRÁTIS Amanhã 08:00 - 13:00 em itens elegíveis acima de R$49. Se pedir dentro de 6 hrs"
    private val lenta = "Entrega GRÁTIS Terça-feira, 12 de Janeiro."

    @Test fun regraDoFrete() {
        assertFalse(Amazon.entregaGratis(listOf(rapida), 48.06))
        assertTrue(Amazon.entregaGratis(listOf(rapida), 49.0))
        assertTrue(Amazon.entregaGratis(listOf(lenta), 44.65))
        assertTrue(Amazon.entregaGratis(listOf("Entrega GRÁTIS: ter., 12 de jan. Ou Entrega GRÁTIS amanhã em pedidos acima de R$ 49"), 20.0))
        assertFalse(Amazon.entregaGratis(listOf("Entrega GRÁTIS no seu primeiro pedido"), 20.0))
        assertFalse(Amazon.entregaGratis(listOf("R$ 12,90 de entrega"), 20.0))
        assertFalse(Amazon.entregaGratis(emptyList(), 20.0))
    }

    @Test fun pegaAMaisBarataComFreteGratis() {
        val json = """{"product_results":{"title":"Jogo","extracted_price":48.06,"delivery":["$rapida"]},
            "other_sellers":[
              {"extracted_price":30.0,"delivery":["R$ 15,00 de entrega"],"sold_by":"A"},
              {"extracted_price":20.0,"delivery":["$lenta"],"notes":["Usado - Bom"]},
              {"extracted_price":44.65,"delivery":["$lenta"]}]}"""
        assertEquals(44.65, (Amazon.escolher(json) as Leitura.Ok).preco, 0.001)
    }

    @Test fun semFreteGratisFalhaEDizOQueLeu() {
        val json = """{"purchase_options":{"buy_new":{"extracted_price":48.06,"delivery":["$rapida"]},"buy_used":{"extracted_price":10.0,"delivery":["$lenta"]}}}"""
        val f = Amazon.escolher(json) as Leitura.Falha
        assertTrue(f.motivo, f.motivo.contains("48,06"))
        assertTrue((Amazon.escolher("""{"error":"x"}""") as Leitura.Falha).motivo.contains("não trouxe preço"))
    }

    @Test fun soLinkCompletoDoBrasil() {
        assertEquals("6556163457", Amazon.codigo("https://www.amazon.com.br/dp/6556163457?x=1"))
        assertNull(Amazon.codigo("https://www.amazon.com/dp/6556163457"))
        assertNull(Amazon.codigo("https://a.co/d/abc"))
    }
}
