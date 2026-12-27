package com.rubem.promocao

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

const val CANAL = "precos"

object Checagem {
    private val trava = Mutex()

    /** Verifica todos os produtos, ou só [so]. [forcar] ignora o limite de uma busca por dia. */
    suspend fun rodar(context: Context, so: Long? = null, forcar: Boolean = false) = trava.withLock {
        withContext(Dispatchers.IO) {
            val dao = Banco.abrir(context).produtos()
            val lista = if (so != null) listOfNotNull(dao.um(so)) else dao.todos()
            for (p in lista) {
                ensureActive()
                // Um item começado termina e é gravado mesmo se a tela fechar: a busca já pode ter gasto cota.
                withContext(NonCancellable) { verificar(context, dao, p, forcar) }
            }
        }
    }

    private suspend fun verificar(context: Context, dao: ProdutoDao, salvo: Produto, forcar: Boolean) {
        var p = salvo
        if (Links.ehCurto(p.link)) {
            val completo = Links.expandir(p.link, Leitor::redirecionamento)
            dao.gravarLink(p.id, p.link, completo ?: p.link, if (completo == null) "não consegui converter o link curto" else null)
            if (completo == null) return
            p = dao.um(p.id) ?: return
        }
        // Amazon só é lida pela SerpApi (link completo da amazon.com.br e chave salva); sem isso, fica com o Keepa.
        val amazon = Amazon.codigo(p.link)
        if (Links.ehAmazon(p.link) && (amazon == null || !Serp.temChave(context))) return
        var link = p.link
        var detalhe: String? = null
        val busca = Serp.item(link)
        val leitura = if (amazon != null) {
            val antes = Serp.tentativa(context, p.id)
            val agora = System.currentTimeMillis()
            if (!forcar && !Serp.venceu(maxOf(antes, p.lidoEm ?: 0L), agora)) return
            Serp.marcarTentativa(context, p.id, agora)
            detalhe = "Amazon, frete grátis"
            try {
                Amazon.escolher(Amazon.ler(context, amazon))
            } catch (e: Serp.Erro) {
                if (!e.gastou) Serp.marcarTentativa(context, p.id, antes)
                Leitura.Falha(e.message.orEmpty())
            }
        } else if (busca != null) {
            val antes = Serp.tentativa(context, p.id)
            val agora = System.currentTimeMillis()
            if (!forcar && !Serp.venceu(maxOf(antes, p.lidoEm ?: 0L), agora)) return
            Serp.marcarTentativa(context, p.id, agora)
            try {
                val (item, oferta) = Serp.atualizar(context, busca)
                link = Serp.montar(item)
                detalhe = "${oferta.loja}, ${oferta.frete}"
                Leitura.Ok(oferta.total, null)
            } catch (e: Serp.Erro) {
                // Sem gasto (sem rede, sem chave, cota esgotada): tenta de novo no próximo ciclo.
                if (!e.gastou) Serp.marcarTentativa(context, p.id, antes)
                Leitura.Falha(e.message.orEmpty())
            }
        } else if (MercadoLivre.eh(link)) {
            val codigo = MercadoLivre.resolver(link, Leitor::redirecionamento)
            if (codigo == null) {
                Leitura.Falha("não achei o código do produto neste link do Mercado Livre")
            } else {
                link = MercadoLivre.limpo(codigo)
                MercadoLivre.ler(context, codigo)
            }
        } else {
            Leitor.ler(link)
        }
        // Relê o item: o usuário pode ter editado ou apagado enquanto a página carregava.
        val atual = dao.um(p.id)?.takeIf { it.link == p.link } ?: return
        when (leitura) {
            is Leitura.Falha -> dao.gravarLink(p.id, p.link, link, Links.erroComEndereco(leitura.motivo, leitura.onde))
            is Leitura.Ok -> {
                val preco = leitura.preco
                var avisado = atual.avisado
                if (atual.alvo <= 0 || preco > atual.alvo + 0.001) avisado = null
                if (Links.deveAvisar(preco, atual.alvo, atual.ultimo, avisado)) {
                    if (notificar(context, atual.copy(link = link), preco, detalhe) && atual.alvo > 0) avisado = preco
                }
                dao.gravarPreco(p.id, p.link, link, preco, System.currentTimeMillis(), avisado)
            }
        }
    }

    fun podeAvisar(c: Context): Boolean {
        val gerente = c.getSystemService(NotificationManager::class.java)
        val permitido = android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permitido && gerente.areNotificationsEnabled() &&
            gerente.getNotificationChannel(CANAL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notificar(c: Context, p: Produto, preco: Double, detalhe: String?): Boolean {
        val caiu = p.ultimo != null && preco < p.ultimo - 0.001
        val texto = listOfNotNull(
            p.nome,
            detalhe,
            if (caiu) "era ${Links.dinheiro(p.ultimo!!)}" else null,
        ).joinToString(" · ")
        return mostrar(
            c, p.id.toInt(), (if (caiu) "Baixou: " else "Chegou no alvo: ") + Links.dinheiro(preco), texto,
            Intent(Intent.ACTION_VIEW, Uri.parse(Serp.destino(p.link))),
        )
    }

    fun testarAviso(c: Context): Boolean =
        mostrar(c, 0, "Aviso de teste", "Os avisos do Promoção estão funcionando.", Intent(c, MainActivity::class.java))

    private fun mostrar(c: Context, id: Int, titulo: String, texto: String, abrir: Intent): Boolean {
        if (!podeAvisar(c)) return false
        val toque = PendingIntent.getActivity(c, id, abrir, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        c.getSystemService(NotificationManager::class.java).notify(
            id,
            NotificationCompat.Builder(c, CANAL)
                .setSmallIcon(R.drawable.aviso)
                .setContentTitle(titulo)
                .setContentText(texto)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setContentIntent(toque)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    fun criarCanal(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CANAL, "Quedas de preço", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    fun agendar(c: Context) {
        val pedido = PeriodicWorkRequestBuilder<Trabalho>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c)
            .enqueueUniquePeriodicWork("checagem", ExistingPeriodicWorkPolicy.KEEP, pedido)
    }
}

class Trabalho(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Checagem.rodar(applicationContext)
        return Result.success()
    }
}
