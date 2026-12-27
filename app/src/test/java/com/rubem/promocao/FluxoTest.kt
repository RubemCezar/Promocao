package com.rubem.promocao

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Checagem inteira (banco, SerpApi de mentira e notificação), sem tocar na internet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FluxoTest {
    private lateinit var c: Context
    private lateinit var servidor: MockWebServer
    private lateinit var dao: ProdutoDao
    private val pedidos = CopyOnWriteArrayList<String>()
    private var responder: (String) -> Pair<Int, String> = { 500 to "" }

    @Before fun abrir() {
        c = ApplicationProvider.getApplicationContext()
        shadowOf(c as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        Checagem.criarCanal(c)
        servidor = MockWebServer()
        servidor.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                pedidos += request.path.orEmpty()
                val (s, corpo) = responder(request.path.orEmpty())
                return MockResponse().setResponseCode(s).setBody(corpo)
            }
        }
        servidor.start()
        Serp.servidor = "http://127.0.0.1:${servidor.port}"
        Serp.salvarChave(c, "chave-teste")
        dao = Banco.abrir(c).produtos()
        runBlocking { dao.todos().forEach { dao.apagar(it) } }
    }

    @After fun fechar() = servidor.shutdown()

    private fun lojas(total: Double, loja: String = "L", proxima: String = "") =
        """{"product_results":{"stores":[{"name":"$loja","extracted_total":$total,"shipping":"Grátis","link":"https://$loja.com/p"}],"stores_next_page_token":"$proxima"}}"""

    private fun criar(ultimo: Double? = 50.0, alvo: Double = 0.0, lidoEm: Long? = null, paginas: Int = 1) = runBlocking {
        val item = Serp.Item("puxa conversa direito", "9", "Puxa Conversa Direito", "velho", paginas = paginas)
        dao.inserir(Produto(nome = "Jogo", link = Serp.montar(item), alvo = alvo, ultimo = ultimo, menor = ultimo, lidoEm = lidoEm))
    }
    private fun rodar(so: Long? = null, forcar: Boolean = false) = runBlocking { Checagem.rodar(c, so, forcar) }
    private fun um(id: Long) = runBlocking { dao.um(id)!! }
    private fun avisos() = shadowOf(c.getSystemService(NotificationManager::class.java)).allNotifications.map {
        it.extras.getString("android.title").orEmpty().replace('\u00a0', ' ') + "|" + it.extras.getCharSequence("android.text")
    }

    @Test fun quedaAvisaEGrava() {
        responder = { 200 to lojas(37.8, "Booklover") }
        val id = criar()
        rodar()
        assertEquals(37.8, um(id).ultimo!!, 0.001)
        assertEquals("Booklover", Serp.item(um(id).link)!!.loja)
        assertEquals(1, avisos().size)
        assertTrue(avisos()[0], avisos()[0].startsWith("Baixou: R$ 37,80|Jogo · Booklover, frete grátis"))
        rodar()
        assertEquals("uma busca por dia", 1, pedidos.size)
        rodar(id, forcar = true)
        assertEquals(2, pedidos.size)
    }

    @Test fun recemMonitoradoNaoConsultaDeNovo() {
        criar(lidoEm = System.currentTimeMillis())
        rodar()
        assertEquals(0, pedidos.size)
    }

    @Test fun semChaveNaoPerdeODia() {
        Serp.salvarChave(c, "")
        val id = criar()
        rodar()
        assertTrue(um(id).erro!!.contains("falta configurar"))
        assertEquals(50.0, um(id).ultimo!!, 0.001)
        Serp.salvarChave(c, "x")
        responder = { 200 to lojas(49.0) }
        rodar()
        assertNull(um(id).erro)
        assertEquals(49.0, um(id).ultimo!!, 0.001)
    }

    @Test fun cotaEsgotadaNaoTentaNovaBusca() {
        responder = { 429 to "" }
        criar()
        rodar()
        assertEquals(1, pedidos.size)
    }

    @Test fun codigoVencidoBuscaDeNovo() {
        responder = { q ->
            when {
                "google_shopping" in q -> 200 to """{"shopping_results":[
                    {"title":"Outro","product_id":"1","immersive_product_page_token":"errado"},
                    {"title":"Puxa Conversa Direito","product_id":"9","immersive_product_page_token":"novo"}]}"""
                "page_token=novo" in q -> 200 to lojas(45.0)
                else -> 400 to ""
            }
        }
        val id = criar()
        rodar()
        assertEquals("novo", Serp.item(um(id).link)!!.token)
        assertEquals(45.0, um(id).ultimo!!, 0.001)
        assertEquals(3, pedidos.size)
    }

    @Test fun duasPaginasPegamAMaisBarata() {
        responder = { q -> 200 to if ("next_page_token=p2" in q) lojas(30.0, "Barata") else lojas(40.0, "Cara", "p2") }
        val id = criar(paginas = 2)
        rodar()
        assertEquals(30.0, um(id).ultimo!!, 0.001)
        assertEquals("Barata", Serp.item(um(id).link)!!.loja)
        assertEquals(2, Serp.item(um(id).link)!!.paginas)
    }

    @Test fun segundaPaginaFalhouNaoTrocaOPreco() {
        responder = { q -> if ("next_page_token" in q) 500 to "" else 200 to lojas(60.0, "Cara", "p2") }
        val id = criar(paginas = 2)
        rodar()
        assertEquals(50.0, um(id).ultimo!!, 0.001)
        assertNotNull(um(id).erro)
        rodar()
        assertEquals("já gastou busca hoje: não insiste", 2, pedidos.size)
    }

    @Test fun alvoAvisaUmaVezSo() {
        responder = { 200 to lojas(38.0) }
        val id = criar(ultimo = 38.0, alvo = 40.0)
        rodar()
        assertTrue(avisos()[0].startsWith("Chegou no alvo: "))
        assertEquals(38.0, um(id).avisado!!, 0.001)
        c.getSystemService(NotificationManager::class.java).cancelAll()
        rodar(id, forcar = true)
        assertEquals(0, avisos().size)
    }

    @Test fun editarDuranteAChecagemNaoPerdeNada() {
        val id = criar()
        responder = {
            runBlocking { dao.editar(id, "Nome novo", null, 35.0) }
            200 to lojas(37.0)
        }
        rodar()
        val p = um(id)
        assertEquals("Nome novo", p.nome)
        assertEquals(35.0, p.alvo, 0.001)
        assertEquals(37.0, p.ultimo!!, 0.001)
        assertEquals("37 não chegou no alvo de 35", 0, avisos().size)
    }

    @Test fun apagarDuranteAChecagemNaoRessuscita() {
        val id = criar()
        responder = { runBlocking { dao.apagar(dao.um(id)!!) }; 200 to lojas(10.0) }
        rodar()
        assertNull(runBlocking { dao.um(id) })
        assertEquals(0, avisos().size)
    }

    @Test fun trocarLinkZeraOHistorico() = runBlocking {
        val id = dao.inserir(Produto(nome = "A", link = "https://loja.com/1", alvo = 0.0, ultimo = 5.0, menor = 4.0))
        dao.editar(id, "A", "https://loja.com/2", 0.0)
        assertNull(dao.um(id)!!.ultimo)
        assertNull(dao.um(id)!!.menor)
    }

    @Test fun contaBuscasRestantes() {
        responder = { 200 to """{"total_searches_left":243}""" }
        assertEquals(243, Serp.restantes(c))
        responder = { 401 to "" }
        assertNull(Serp.restantes(c))
    }

    @Test fun avisoDesligadoNaoContaComoAvisado() {
        responder = { 200 to lojas(38.0) }
        shadowOf(c.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val id = criar(ultimo = 50.0, alvo = 40.0)
        rodar()
        assertNull(um(id).avisado)
        assertFalse(Checagem.testarAviso(c))
    }

    private fun amazon(preco: Double) =
        """{"product_results":{"extracted_price":$preco,"delivery":["Entrega GRÁTIS"]}}"""

    @Test fun amazonLeUmaVezPorDiaEAvisaNaQueda() {
        responder = { 200 to amazon(44.65) }
        val id = runBlocking {
            dao.inserir(Produto(nome = "Jogo", link = "https://www.amazon.com.br/dp/6556163457", alvo = 0.0, ultimo = 48.0, menor = 48.0))
        }
        rodar()
        rodar()
        assertEquals(1, pedidos.size)
        assertTrue(pedidos[0], "engine=amazon_product" in pedidos[0] && "asin=6556163457" in pedidos[0])
        assertEquals(44.65, um(id).ultimo!!, 0.001)
        assertTrue(avisos()[0], avisos()[0].startsWith("Baixou: R$ 44,65|Jogo · Amazon, frete grátis"))
    }

    @Test fun amazonSemChaveNaoConsulta() {
        Serp.salvarChave(c, "")
        val id = runBlocking { dao.inserir(Produto(nome = "J", link = "https://www.amazon.com.br/dp/6556163457", alvo = 0.0)) }
        rodar()
        assertEquals(0, pedidos.size)
        assertNull(um(id).erro)
    }
}
