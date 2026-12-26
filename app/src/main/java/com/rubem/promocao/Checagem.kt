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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

const val CANAL = "precos"

object Checagem {
    private val trava = Mutex()

    suspend fun rodar(context: Context, consultar: Long? = null) = trava.withLock {
        withContext(Dispatchers.IO) {
            val dao = Banco.abrir(context).produtos()
            for (p in dao.todos()) {
                if (Links.ehCurto(p.link)) {
                    val completo = Links.expandir(p.link, Leitor::redirecionamento)
                    val atual = dao.um(p.id) ?: continue
                    if (atual.link == p.link) dao.atualizar(
                        if (completo != null) atual.copy(link = completo, erro = null)
                        else atual.copy(erro = "não consegui converter o link curto")
                    )
                }
                if (Links.ehAmazon(p.link)) continue
                var link = p.link
                val busca = Serp.item(link)
                // Itens de busca gastam cota: uma vez por dia, salvo pedido no próprio cartão.
                if (busca != null && consultar != p.id &&
                    !Serp.venceu(Serp.tentativa(context, p.id), System.currentTimeMillis())
                ) continue
                val leitura = if (busca != null) {
                    Serp.marcarTentativa(context, p.id)
                    try {
                        val (item, oferta) = Serp.atualizar(context, busca)
                        link = Serp.montar(item)
                        Leitura.Ok(oferta.total, null)
                    } catch (e: Serp.Erro) {
                        Leitura.Falha(e.message.orEmpty())
                    } catch (e: org.json.JSONException) {
                        Leitura.Falha("a SerpApi respondeu num formato inesperado")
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
                var atual = dao.um(p.id) ?: continue
                if (atual.link != p.link) continue
                atual = atual.copy(link = link)
                when (leitura) {
                    is Leitura.Falha -> dao.atualizar(atual.copy(erro = Links.erroComEndereco(leitura.motivo, leitura.onde)))
                    is Leitura.Ok -> {
                        val preco = leitura.preco
                        var avisado = atual.avisado
                        if (atual.alvo <= 0 || preco > atual.alvo + 0.001) avisado = null
                        if (Links.deveAvisar(preco, atual.alvo, atual.ultimo, avisado)) {
                            if (notificar(context, atual, preco) && atual.alvo > 0) avisado = preco
                        }
                        dao.atualizar(
                            atual.copy(
                                ultimo = preco,
                                menor = minOf(preco, atual.menor ?: preco),
                                lidoEm = System.currentTimeMillis(),
                                erro = null,
                                avisado = avisado,
                            )
                        )
                    }
                }
            }
        }
    }

    private fun notificar(c: Context, p: Produto, preco: Double): Boolean {
        val gerente = c.getSystemService(NotificationManager::class.java)
        val permitido = ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33
        if (!permitido || !gerente.areNotificationsEnabled()) return false
        val abrir = PendingIntent.getActivity(
            c, p.id.toInt(), Intent(Intent.ACTION_VIEW, Uri.parse(Serp.destino(p.link))),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        gerente.notify(
            p.id.toInt(),
            NotificationCompat.Builder(c, CANAL)
                .setSmallIcon(R.drawable.aviso)
                .setContentTitle("Baixou: ${Links.dinheiro(preco)}")
                .setContentText(if (p.alvo <= 0 && p.ultimo != null) "${p.nome} (era ${Links.dinheiro(p.ultimo)})" else p.nome)
                .setContentIntent(abrir)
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
