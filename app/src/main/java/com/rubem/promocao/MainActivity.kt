package com.rubem.promocao

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val compartilhado = mutableStateOf<String?>(null)
    private val pedirAviso = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receber(intent)
        if (Build.VERSION.SDK_INT >= 33) pedirAviso.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF1B7F4B))) {
                Tela()
            }
        }
    }

    private val novaVersao = mutableStateOf<Atualizador.Versao?>(null)
    private val baixando = mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            novaVersao.value = withContext(Dispatchers.IO) { Atualizador.buscar(applicationContext) }
        }
    }

    private fun atualizar(v: Atualizador.Versao) {
        baixando.value = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { Atualizador.baixarEInstalar(applicationContext, v) }
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Falha ao atualizar. Tente de novo.", Toast.LENGTH_LONG).show()
            } finally {
                baixando.value = false
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receber(intent)
    }

    private fun receber(i: Intent) {
        if (i.action != Intent.ACTION_SEND) return
        compartilhado.value = i.getStringExtra(Intent.EXTRA_TEXT)?.let(Links::extrair)
    }

    private fun abrir(link: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
            .onFailure { Toast.makeText(this, "Não consegui abrir o link", Toast.LENGTH_SHORT).show() }
    }

    /** O app do Keepa não recebe links: copia o código do produto e abre o app. Sem o app, abre o site. */
    private fun abrirKeepa(pagina: String) {
        val app = packageManager.getLaunchIntentForPackage("com.keepa.mobile")
        if (app == null) {
            abrir(pagina)
            return
        }
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("código", pagina.takeLast(10)))
        Toast.makeText(this, "Código copiado. Cole na busca do Keepa.", Toast.LENGTH_LONG).show()
        runCatching { startActivity(app) }.onFailure { abrir(pagina) }
    }

    private fun copiar(texto: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("endereço", texto))
        Toast.makeText(this, "Endereço copiado", Toast.LENGTH_SHORT).show()
    }

    @Composable
    private fun Tela() {
        val dao = remember { Banco.abrir(this).produtos() }
        val lista by dao.observar().collectAsState(initial = emptyList())
        var editando by remember { mutableStateOf<Produto?>(null) }
        var apagando by remember { mutableStateOf<Produto?>(null) }
        var verificando by remember { mutableStateOf(false) }
        var configurando by remember { mutableStateOf(false) }
        var buscando by remember { mutableStateOf(false) }
        var chaveSerp by remember { mutableStateOf(false) }

        fun verificar(consultar: Long? = null) {
            if (verificando) return
            verificando = true
            lifecycleScope.launch {
                try { Checagem.rodar(applicationContext, consultar) } finally { verificando = false }
            }
        }

        LaunchedEffect(compartilhado.value) {
            compartilhado.value?.let {
                editando = Produto(nome = "", link = it, alvo = 0.0)
                compartilhado.value = null
            }
        }

        Scaffold(
            floatingActionButton = {
                ExtendedFloatingActionButton(onClick = { editando = Produto(nome = "", link = "", alvo = 0.0) }) {
                    Text("+ Produto")
                }
            },
        ) { margem ->
            LazyColumn(
                Modifier.padding(margem).fillMaxSize(),
                contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Promoção", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                        Button(onClick = { verificar() }, enabled = !verificando) {
                            Text(if (verificando) "Verificando…" else "Verificar agora")
                        }
                    }
                }
                item {
                    Column {
                        Button(onClick = { buscando = true }) { Text("Buscar nas lojas") }
                        Row {
                            TextButton(onClick = { chaveSerp = true }) { Text("Chave da SerpApi") }
                            TextButton(onClick = { configurando = true }) { Text("Chave do Mercado Livre") }
                        }
                    }
                }
                novaVersao.value?.let { v ->
                    item {
                        Button(onClick = { atualizar(v) }, enabled = !baixando.value, modifier = Modifier.fillMaxWidth()) {
                            Text(if (baixando.value) "Baixando…" else "Atualizar (versão ${v.codigo})")
                        }
                    }
                }
                if (lista.isEmpty()) item {
                    Text("Toque em + Produto ou compartilhe um link de loja com o app.")
                }
                items(lista, key = { it.id }) { p ->
                    Cartao(p, { editando = p }, { apagando = p }, { verificar(p.id) }, verificando)
                }
            }
        }

        editando?.let { p ->
            Formulario(p, onFechar = { editando = null }) { novo ->
                editando = null
                lifecycleScope.launch {
                    if (novo.id == 0L) dao.inserir(novo) else dao.atualizar(novo)
                    verificar()
                }
            }
        }

        if (buscando) {
            Busca(onFechar = { buscando = false }, pedirChave = { chaveSerp = true }) { novo ->
                buscando = false
                lifecycleScope.launch {
                    val id = dao.inserir(novo)
                    Serp.marcarTentativa(applicationContext, id)
                }
            }
        }

        if (chaveSerp) ChaveSerp(onFechar = { chaveSerp = false })

        if (configurando) {
            ChaveMercadoLivre(onFechar = { configurando = false }) {
                configurando = false
                verificar()
            }
        }

        apagando?.let { p ->
            AlertDialog(
                onDismissRequest = { apagando = null },
                title = { Text("Apagar produto?") },
                text = { Text(p.nome) },
                confirmButton = {
                    TextButton(onClick = { apagando = null; lifecycleScope.launch { dao.apagar(p) } }) { Text("Apagar") }
                },
                dismissButton = { TextButton(onClick = { apagando = null }) { Text("Cancelar") } },
            )
        }
    }

    @Composable
    private fun Cartao(p: Produto, editar: () -> Unit, apagar: () -> Unit, consultar: () -> Unit, verificando: Boolean) {
        val busca = Serp.item(p.link)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(p.nome, style = MaterialTheme.typography.titleMedium)
                Text(if (p.alvo > 0) "Alvo: ${Links.dinheiro(p.alvo)}" else "Sem alvo: avisa em qualquer queda")
                val data = p.lidoEm?.let { SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(it)) }
                if (Links.ehAmazon(p.link)) {
                    Text("Amazon: o aviso vem do Keepa. Crie o alerta lá.")
                    if (p.erro != null && Links.ehCurto(p.link)) Text("Falhou: ${p.erro}", color = MaterialTheme.colorScheme.error)
                } else if (p.erro != null) {
                    Text("Falhou: ${Links.motivo(p.erro)}", color = MaterialTheme.colorScheme.error)
                    Links.endereco(p.erro)?.let { onde ->
                        Text(
                            "Parou em: $onde",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { copiar(onde) }) { Text("Copiar endereço") }
                    }
                    if (p.ultimo != null) Text("Última leitura certa: ${Links.dinheiro(p.ultimo)} em $data")
                } else if (p.ultimo != null) {
                    Text(Links.dinheiro(p.ultimo), style = MaterialTheme.typography.headlineSmall)
                    Text("Menor visto: ${Links.dinheiro(p.menor ?: p.ultimo)} · lido em $data")
                    if (p.ultimo <= p.alvo + 0.001) Text("Chegou no alvo", color = MaterialTheme.colorScheme.primary)
                } else {
                    Text("Ainda não verificado")
                }
                if (busca != null) {
                    Text(busca.titulo, style = MaterialTheme.typography.bodySmall)
                    if (p.ultimo != null) {
                        Text("Mais barato: ${busca.loja} (${if (busca.comFrete) "total com frete" else "frete não informado"})")
                    }
                    Text("Busca automática 1 vez por dia.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = consultar, enabled = !verificando) { Text("Consultar agora (gasta busca)") }
                }
                if (MercadoLivre.eh(p.link)) {
                    Text(
                        "Mercado Livre: menor oferta entre vendedores, pela API.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row {
                    TextButton(onClick = { abrir(Serp.destino(p.link)) }) { Text("Abrir loja") }
                    Links.keepa(p.link)?.let { k -> TextButton(onClick = { abrirKeepa(k) }) { Text("Ver no Keepa") } }
                }
                Row {
                    TextButton(onClick = editar) { Text("Editar") }
                    TextButton(onClick = apagar) { Text("Apagar") }
                }
            }
        }
    }

    @Composable
    private fun Busca(onFechar: () -> Unit, pedirChave: () -> Unit, monitorar: (Produto) -> Unit) {
        var termo by remember { mutableStateOf("") }
        var alvo by remember { mutableStateOf("") }
        var carregando by remember { mutableStateOf(false) }
        var aviso by remember { mutableStateOf<String?>(null) }
        var achados by remember { mutableStateOf<List<Serp.Achado>>(emptyList()) }
        var escolhido by remember { mutableStateOf<Serp.Achado?>(null) }
        var ofertas by remember { mutableStateOf<List<Serp.Oferta>>(emptyList()) }
        val escopo = rememberCoroutineScope()
        val falar = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { termo = it }
        }
        val valor = if (alvo.isBlank()) 0.0 else Links.lerValor(alvo)

        fun <T> consultar(pedido: () -> T, pronto: (T) -> Unit) {
            carregando = true
            aviso = null
            escopo.launch {
                try {
                    pronto(withContext(Dispatchers.IO) { pedido() })
                } catch (e: Serp.Erro) {
                    aviso = e.message
                } catch (e: org.json.JSONException) {
                    aviso = "a SerpApi respondeu num formato inesperado"
                } finally {
                    carregando = false
                }
            }
        }

        AlertDialog(
            onDismissRequest = onFechar,
            title = { Text("Buscar nas lojas") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val produto = escolhido
                    if (produto == null) {
                        OutlinedTextField(termo, { termo = it }, label = { Text("O que você quer comprar?") })
                        TextButton(onClick = {
                            val pedido = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                            runCatching { falar.launch(pedido) }
                                .onFailure { aviso = "use o microfone do teclado neste celular" }
                        }) { Text("🎤 Falar o nome") }
                        Button(
                            onClick = {
                                if (!Serp.temChave(this@MainActivity)) pedirChave()
                                else consultar({ Serp.buscar(applicationContext, termo) }) {
                                    achados = it.filter { a -> Serp.combina(a.titulo, termo) }.take(20)
                                    if (achados.isEmpty()) {
                                        aviso = "nenhum resultado tem todas essas palavras; tente um nome mais curto"
                                    }
                                }
                            },
                            enabled = termo.isNotBlank() && !carregando,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Buscar (gasta 1 busca)") }
                    } else {
                        Text(produto.titulo, style = MaterialTheme.typography.titleSmall)
                        ofertas.forEach { o ->
                            OutlinedButton(onClick = { abrir(o.link) }, modifier = Modifier.fillMaxWidth(), enabled = o.link.isNotEmpty()) {
                                Text("${o.loja}: ${Links.dinheiro(o.total)}${if (o.comFrete) "" else " + frete?"}")
                            }
                        }
                        if (ofertas.isNotEmpty()) {
                            OutlinedTextField(
                                alvo, { alvo = it }, label = { Text("Preço-alvo (opcional)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            )
                            Button(
                                onClick = {
                                    val melhor = ofertas.first()
                                    val item = Serp.Item(
                                        termo.trim(), produto.id, produto.titulo, produto.token,
                                        melhor.loja, melhor.comFrete, melhor.link,
                                    )
                                    monitorar(
                                        Produto(
                                            nome = termo.trim(), link = Serp.montar(item), alvo = valor!!,
                                            ultimo = melhor.total, menor = melhor.total, lidoEm = System.currentTimeMillis(),
                                        )
                                    )
                                },
                                enabled = valor != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Monitorar este produto") }
                        }
                        TextButton(onClick = { escolhido = null; ofertas = emptyList(); aviso = null }) { Text("Voltar à lista") }
                    }
                    if (carregando) Text("Buscando…")
                    aviso?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (produto == null) {
                        if (achados.isNotEmpty()) Text("Toque no produto certo (ver as lojas gasta 1 busca):")
                        achados.forEach { a ->
                            OutlinedButton(
                                shape = RoundedCornerShape(12.dp),
                                onClick = {
                                    consultar({ Serp.lojas(applicationContext, a.token) }) {
                                        ofertas = it
                                        escolhido = a
                                        if (it.isEmpty()) aviso = "sem ofertas para este produto"
                                    }
                                },
                                enabled = !carregando,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("${a.titulo}\n${a.preco} · ${a.loja}") }
                        }
                        Text("Ou abra no navegador, sem gastar busca:")
                        Links.buscas(termo).forEach { (nome, pagina) ->
                            TextButton(onClick = { abrir(pagina) }, enabled = termo.isNotBlank()) { Text(nome) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onFechar) { Text("Fechar") } },
        )
    }

    @Composable
    private fun ChaveSerp(onFechar: () -> Unit) {
        var chave by remember { mutableStateOf("") }
        val jaTem = remember { Serp.temChave(this) }
        AlertDialog(
            onDismissRequest = onFechar,
            title = { Text("Chave da SerpApi") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        chave, { chave = it },
                        label = { Text(if (jaTem) "Chave (salva)" else "Cole a chave (Private API Key)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                    )
                    Text("Fica só neste celular e é enviada apenas à SerpApi.")
                    TextButton(onClick = { abrir("https://serpapi.com/manage-api-key") }) { Text("Abrir a página da chave") }
                }
            },
            confirmButton = {
                TextButton(enabled = chave.isNotBlank(), onClick = { Serp.salvarChave(this, chave); onFechar() }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = onFechar) { Text("Cancelar") } },
        )
    }

    @Composable
    private fun ChaveMercadoLivre(onFechar: () -> Unit, onSalvo: () -> Unit) {
        var id by remember { mutableStateOf(MercadoLivre.id(this)) }
        var chave by remember { mutableStateOf("") }
        val jaTem = remember { MercadoLivre.temChave(this) }
        AlertDialog(
            onDismissRequest = onFechar,
            title = { Text("Chave do Mercado Livre") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(id, { id = it }, label = { Text("ID do aplicativo (App ID)") }, singleLine = true)
                    OutlinedTextField(
                        chave, { chave = it },
                        label = { Text(if (jaTem) "Chave secreta (salva)" else "Chave secreta (Client Secret)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                    )
                    Text("Fica só neste celular e é enviada apenas ao Mercado Livre.")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = id.isNotBlank() && (jaTem || chave.isNotBlank()),
                    onClick = { MercadoLivre.salvar(this, id, chave); onSalvo() },
                ) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = onFechar) { Text("Cancelar") } },
        )
    }

    @Composable
    private fun Formulario(p: Produto, onFechar: () -> Unit, onSalvar: (Produto) -> Unit) {
        var nome by remember(p) { mutableStateOf(p.nome) }
        var link by remember(p) { mutableStateOf(p.link) }
        var alvo by remember(p) {
            mutableStateOf(if (p.alvo > 0) String.format(Locale("pt", "BR"), "%.2f", p.alvo) else "")
        }
        val linkOk = Links.extrair(link)
        val valor = if (alvo.isBlank()) 0.0 else Links.lerValor(alvo)
        AlertDialog(
            onDismissRequest = onFechar,
            title = { Text(if (p.id == 0L) "Novo produto" else "Editar produto") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(nome, { nome = it }, label = { Text("Nome") })
                    if (!Serp.eh(p.link)) {
                        OutlinedTextField(link, { link = it }, label = { Text("Link do produto") }, maxLines = 3)
                    }
                    OutlinedTextField(
                        alvo, { alvo = it }, label = { Text("Preço-alvo (opcional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    if (linkOk != null && Links.ehAmazon(linkOk) && !Links.ehCurto(linkOk) && Links.keepa(linkOk) == null) {
                        Text("Para o botão do Keepa, use o link completo da amazon.com.br (com /dp/).")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = nome.isNotBlank() && linkOk != null && valor != null,
                    onClick = {
                        val mesmoLink = linkOk == p.link
                        val base = if (mesmoLink) p else Produto(id = p.id, nome = "", link = "", alvo = 0.0)
                        onSalvar(
                            base.copy(
                                nome = nome.trim(), link = linkOk!!, alvo = valor!!,
                                avisado = if (mesmoLink && valor == p.alvo) p.avisado else null,
                            )
                        )
                    },
                ) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = onFechar) { Text("Cancelar") } },
        )
    }
}
