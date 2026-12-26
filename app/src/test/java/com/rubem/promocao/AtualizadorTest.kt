package com.rubem.promocao

import org.junit.Assert.*
import org.junit.Test

class AtualizadorTest {
    private fun rel(tag: String, url: String = "https://github.com/RubemCezar/Promocao/releases/download/$tag/Promocao.apk") =
        """{"tag_name":"$tag","assets":[{"name":"Promocao.apk","size":10,"browser_download_url":"$url"}]}"""

    @Test fun maiorMaisNova() = assertEquals(13L, Atualizador.escolher("[${rel("v11")},${rel("v13")},${rel("v12")}]", 11)!!.codigo)
    @Test fun semNovidade() = assertNull(Atualizador.escolher("[${rel("v11")}]", 11))
    @Test fun recusaOutroEndereco() = assertNull(Atualizador.escolher("[${rel("v20", "https://exemplo.com/Promocao.apk")}]", 1))
}
