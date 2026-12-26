package com.rubem.promocao

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** Atualização pelas Releases do GitHub: tag "v<N>" com o arquivo "Promocao.apk"; N é o versionCode. */
object Atualizador {
    private const val API = "https://api.github.com/repos/RubemCezar/Promocao/releases?per_page=20"
    private const val PREFIXO = "https://github.com/RubemCezar/Promocao/releases/download/"
    private const val NOME = "Promocao.apk"
    private const val LIMITE = 80L * 1024 * 1024

    data class Versao(val codigo: Long, val url: String, val tamanho: Long)

    fun escolher(json: String, instalado: Long): Versao? {
        val lista = runCatching { JSONArray(json) }.getOrNull() ?: return null
        var melhor: Versao? = null
        for (i in 0 until lista.length()) {
            val r = lista.optJSONObject(i) ?: continue
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val n = Regex("""v(\d{1,9})""").matchEntire(r.optString("tag_name"))?.groupValues?.get(1)?.toLongOrNull() ?: continue
            val arquivos = r.optJSONArray("assets") ?: continue
            for (j in 0 until arquivos.length()) {
                val a = arquivos.optJSONObject(j) ?: continue
                val url = a.optString("browser_download_url")
                val tamanho = a.optLong("size")
                if (a.optString("name") != NOME || !url.startsWith(PREFIXO, ignoreCase = true)) continue
                if (tamanho in 1..LIMITE && n > instalado && n > (melhor?.codigo ?: 0)) melhor = Versao(n, url, tamanho)
            }
        }
        return melhor
    }

    /** Bloqueante. Nulo = sem versão nova ou sem rede. */
    fun buscar(c: Context): Versao? = runCatching {
        val con = URL(API).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10000
            con.readTimeout = 10000
            con.setRequestProperty("User-Agent", "Promocao")
            if (con.responseCode != 200) return null
            @Suppress("DEPRECATION")
            val info = c.packageManager.getPackageInfo(c.packageName, 0)
            @Suppress("DEPRECATION")
            val instalado = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            escolher(con.inputStream.bufferedReader().use { it.readText() }, instalado)
        } finally {
            con.disconnect()
        }
    }.getOrNull()

    /** Bloqueante. O Android pede a confirmação e só aceita APK com a mesma assinatura. */
    fun baixarEInstalar(c: Context, v: Versao) {
        val instalador = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = instalador.createSession(params)
        try {
            instalador.openSession(id).use { sessao ->
                val con = URL(v.url).openConnection() as HttpURLConnection
                try {
                    con.connectTimeout = 15000
                    con.readTimeout = 30000
                    check(con.responseCode == 200)
                    sessao.openWrite(NOME, 0, v.tamanho).use { saida ->
                        val total = con.inputStream.use { it.copyTo(saida) }
                        check(total == v.tamanho) { "download incompleto" }
                        sessao.fsync(saida)
                    }
                } finally {
                    con.disconnect()
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val retorno = PendingIntent.getBroadcast(c, id, Intent(c, InstalacaoReceiver::class.java), flags)
                sessao.commit(retorno.intentSender)
            }
        } catch (e: Exception) {
            runCatching { instalador.abandonSession(id) }
            throw e
        }
    }
}

class InstalacaoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmar = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> Toast.makeText(context, "Não foi possível instalar a atualização", Toast.LENGTH_LONG).show()
        }
    }
}
