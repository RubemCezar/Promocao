package com.rubem.promocao

import org.junit.Assert.*
import org.junit.Test

class MercadoLivreTest {
    private val verificacao = "https://www.mercadolivre.com.br/gz/account-verification?go=https%3A%2F%2Fwww.mercadolivre.com.br%2Fp%2FMLB19462412%3Fmatt_tool%3D3"

    @Test fun achaCodigo() {
        assertEquals("MLB19462412", MercadoLivre.codigo(verificacao))
        assertEquals("MLB1", MercadoLivre.codigo("https://www.mercadolivre.com.br/nome/p/MLB1?x=1"))
        assertNull(MercadoLivre.codigo("https://golpe.com/p/MLB1"))
        assertNull(MercadoLivre.codigo("https://produto.mercadolivre.com.br/MLB-123-nome"))
    }

    @Test fun segueRedirecionamento() {
        val passos = mapOf("https://meli.la/a" to verificacao, "https://meli.la/fora" to "https://golpe.com/p/MLB1")
        assertEquals("MLB19462412", MercadoLivre.resolver("https://meli.la/a", passos::get))
        assertNull(MercadoLivre.resolver("https://meli.la/fora", passos::get))
    }

    @Test fun menorOfertaNova() {
        val j = """{"results":[{"price":250,"currency_id":"BRL","condition":"new"},{"price":219.9,"currency_id":"BRL"},{"price":90,"currency_id":"BRL","condition":"used"},{"price":5,"currency_id":"USD"}]}"""
        assertEquals(219.9, MercadoLivre.menorPreco(j)!!, 0.001)
        assertNull(MercadoLivre.menorPreco("""{"results":[]}"""))
    }
}
