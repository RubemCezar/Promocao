package com.rubem.promocao

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val compartilhado = mutableStateOf<String?>(null)
    private val podeAvisar = mutableStateOf(true)
    private val pedirAviso = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        podeAvisar.value = Checagem.podeAvisar(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // O app é sempre claro: sem isto, os ícones da barra de status ficam brancos sobre fundo branco.
        val clara = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clara, clara)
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
        podeAvisar.value = Checagem.podeAvisar(this)
        lifecycleScope.launch {
            // Sem rede, mantém o botão que já estava na tela.
            withContext(Dispatchers.IO) { Atualizador.buscar(applicationContext) }?.let { novaVersao.value = it }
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
        val link = i.getStringExtra(Intent.EXTRA_TEXT)?.let(Links::extrair)
        if (link == null) Toast.makeText(this, "Não achei link no que foi compartilhado", Toast.LENGTH_LONG).show()
        compartilhado.value = link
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

    private fun abrirAjustesDeAviso() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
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
        var emAndamento by remember { mutableIntStateOf(0) }
        val verificando = emAndamento > 0
        var configurando by remember { mutableStateOf(false) }
        var buscando by remember { mutableStateOf(false) }
        var chaveSerp by remember { mutableStateOf(false) }

        // Pedidos feitos durante outra verificação entram na fila (a trava da Checagem), não se perdem.
        fun verificar(so: Long? = null, forcar: Boolean = false) {
            emAndamento++
            lifecycleScope.launch {
                try { Checagem.rodar(applicationContext, so, forcar) } finally { emAndamento-- }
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { buscando = true }) { Text("Buscar nas lojas") }
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            TextButton(onClick = { menu = true }) { Text("Configurar") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Chave da SerpApi") }, onClick = { menu = false; chaveSerp = true })
                                DropdownMenuItem(text = { Text("Chave do Mercado Livre") }, onClick = { menu = false; configurando = true })
                                DropdownMenuItem(text = { Text("Testar aviso") }, onClick = {
                                    menu = false
                                    if (!Checagem.testarAviso(applicationContext)) abrirAjustesDeAviso()
                                })
                            }
                        }
                    }
                }
                if (!podeAvisar.value) item {
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("As notificações estão desligadas: o app não consegue avisar quando o preço cair.")
                            TextButton(onClick = { abrirAjustesDeAviso() }) { Text("Ligar notificações") }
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
                    Text("Toque em Buscar nas lojas para achar pelo nome, ou em + Produto para colar um link.")
                }
                items(lista, key = { it.id }) { p ->
                    Cartao(p, { editando = p }, { apagando = p }, { verificar(p.id, forcar = true) }, verificando)
                }
            }
        }

        editando?.let { p ->
            Formulario(p, onFechar = { editando = null }) { nome, link, alvo ->
                editando = null
                lifecycleScope.launch {
                    val id = if (p.id == 0L) dao.inserir(Produto(nome = nome, link = link!!, alvo = alvo))
                    else p.id.also {
                        dao.editar(it, nome, link, alvo)
                        // Produto trocado: não espera o dia seguinte para a primeira busca.
                        if (link != null && link != p.link) Serp.esquecer(applicationContext, it)
                    }
                    verificar(id)
                }
            }
        }

        if (buscando) {
            val monitorados = lista.mapNotNull { Serp.item(it.link)?.id }.toSet()
            Busca(monitorados, onFechar = { buscando = false }, pedirChave = { chaveSerp = true }) { novo ->
                buscando = false
                lifecycleScope.launch { dao.inserir(novo) }
            }
        }

        if (chaveSerp) {
            ChaveSerp(onFechar = { chaveSerp = false }) {
                chaveSerp = false
                verificar()
            }
        }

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
                    TextButton(onClick = { apagando = null; lifecycleScope.launch { dao.apagar(p); Serp.esquecer(applicationContext, p.id) } }) { Text("Apagar") }
                },
                dismissButton = { TextButton(onClick = { apagando = null }) { Text("Cancelar") } },
            )
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Cartao(p: Produto, editar: () -> Unit, apagar: () -> Unit, consultar: () -> Unit, verificando: Boolean) {
        val busca = Serp.item(p.link)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(p.nome, style = MaterialTheme.typography.titleMedium)
                Text(if (p.alvo > 0) "Alvo: ${Links.dinheiro(p.alvo)}" else "Sem alvo: avisa em qualquer queda")
                val data = p.lidoEm?.let { SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(it)) }
                val pelaSerp = Amazon.codigo(p.link) != null && Serp.temChave(this@MainActivity)
                if (Links.ehAmazon(p.link) && !pelaSerp) {
                    Text(
                        if (Amazon.codigo(p.link) != null) "Amazon: salve a chave da SerpApi em Configurar para o app ler o preço."
                        else "Amazon: o app só lê link completo da amazon.com.br. Crie o alerta no Keepa."
                    )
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
                    if (p.alvo > 0 && p.ultimo <= p.alvo + 0.001) Text("Chegou no alvo", color = MaterialTheme.colorScheme.primary)
                } else {
                    Text("Ainda não verificado")
                }
                if (busca != null) {
                    if (!busca.titulo.equals(p.nome, ignoreCase = true)) Text(busca.titulo, style = MaterialTheme.typography.bodySmall)
                    if (p.ultimo != null) {
                        Text("Mais barato: ${busca.loja} (${if (busca.comFrete) "total com frete" else "frete não informado"})")
                    }
                    Text(
                        "Busca automática 1 vez por dia, nas ${if (busca.paginas > 1) "${busca.paginas} primeiras páginas" else "lojas da primeira página"}.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (pelaSerp) {
                    Text(
                        "Amazon: menor preço com frete grátis, em qualquer prazo (pode exigir Prime). Busca 1 vez por dia.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (MercadoLivre.eh(p.link)) {
                    Text(
                        "Mercado Livre: menor oferta entre vendedores, pela API.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                FlowRow {
                    TextButton(onClick = { abrir(Serp.destino(p.link)) }) { Text("Abrir loja") }
                    Links.keepa(p.link)?.let { k -> TextButton(onClick = { abrirKeepa(k) }) { Text("Ver no Keepa") } }
                    if (busca != null || pelaSerp) {
                        TextButton(onClick = consultar, enabled = !verificando) { Text("Consultar agora (gasta ${gasto(busca?.paginas ?: 1)})") }
                    }
                    TextButton(onClick = editar) { Text("Editar") }
                    TextButton(onClick = apagar) { Text("Apagar") }
                }
            }
        }
    }

    private fun gasto(n: Int) = if (n == 1) "1 busca" else "$n buscas"

    @Composable
    private fun Busca(monitorados: Set<String>, onFechar: () -> Unit, pedirChave: () -> Unit, monitorar: (Produto) -> Unit) {
        var termo by remember { mutableStateOf("") }
        // O termo da última busca: é ele que acompanha o produto, mesmo que o campo seja editado depois.
        var buscado by remember { mutableStateOf("") }
        var alvo by remember { mutableStateOf("") }
        var carregando by remember { mutableStateOf(false) }
        var aviso by remember { mutableStateOf<String?>(null) }
        var achados by remember { mutableStateOf<List<Serp.Achado>>(emptyList()) }
        var parecidos by remember { mutableStateOf<List<Serp.Achado>>(emptyList()) }
        var mostrarParecidos by remember { mutableStateOf(false) }
        var escolhido by remember { mutableStateOf<Serp.Achado?>(null) }
        var ofertas by remember { mutableStateOf<List<Serp.Oferta>>(emptyList()) }
        var proxima by remember { mutableStateOf<String?>(null) }
        var paginas by remember { mutableIntStateOf(1) }
        var restantes by remember { mutableStateOf<Int?>(null) }
        val escopo = rememberCoroutineScope()
        val falar = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { termo = it }
        }
        val valor = if (alvo.isBlank()) 0.0 else Links.lerValor(alvo)

        suspend fun contar() {
            if (Serp.temChave(this)) restantes = withContext(Dispatchers.IO) { Serp.restantes(applicationContext) }
        }
        LaunchedEffect(Unit) { contar() }

        fun <T> consultar(pedido: () -> T, pronto: (T) -> Unit) {
            if (!Serp.temChave(this)) return pedirChave()
            carregando = true
            aviso = null
            escopo.launch {
                try {
                    pronto(withContext(Dispatchers.IO) { pedido() })
                } catch (e: Serp.Erro) {
                    aviso = e.message
                } finally {
                    carregando = false
                }
                contar()
            }
        }

        fun buscar() {
            val t = termo.trim()
            consultar({ Serp.buscar(applicationContext, t) }) { todos ->
                buscado = t
                val (certos, outros) = todos.partition { Serp.combina(it.titulo, t) }
                achados = certos.take(20)
                parecidos = outros.take(20)
                mostrarParecidos = false
                if (certos.isEmpty()) aviso = "nenhum resultado tem todas essas palavras; tente um nome mais curto"
            }
        }

        fun voltar() {
            escolhido = null
            ofertas = emptyList()
            aviso = null
        }

        AlertDialog(
            // Tocar fora não fecha: perderia um resultado que já gastou busca. "Voltar" sai das lojas para a lista.
            onDismissRequest = { if (escolhido != null) voltar() else onFechar() },
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text("Buscar nas lojas") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val produto = escolhido
                    if (produto == null) {
                        OutlinedTextField(
                            termo, { termo = it },
                            label = { Text("O que você quer comprar?") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { if (termo.isNotBlank() && !carregando) buscar() }),
                        )
                        TextButton(onClick = {
                            val pedido = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                            runCatching { falar.launch(pedido) }
                                .onFailure { aviso = "use o microfone do teclado neste celular" }
                        }) { Text("🎤 Falar o nome") }
                        Button(
                            onClick = { buscar() },
                            enabled = termo.isNotBlank() && !carregando,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (carregando) "Buscando…" else "Buscar (gasta 1 busca)") }
                        restantes?.let { Text("Restam ${gasto(it)} no mês.", style = MaterialTheme.typography.bodySmall) }
                        aviso?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (achados.isNotEmpty()) Text("Toque no produto certo (ver as lojas gasta 1 busca):")
                        (if (mostrarParecidos) achados + parecidos else achados).forEach { a ->
                            OutlinedButton(
                                shape = RoundedCornerShape(12.dp),
                                onClick = {
                                    consultar({ Serp.lojas(applicationContext, a.token) }) {
                                        ofertas = it.ofertas
                                        proxima = it.proxima
                                        paginas = 1
                                        escolhido = a
                                        if (it.ofertas.isEmpty()) aviso = "sem ofertas para este produto"
                                    }
                                },
                                enabled = !carregando,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("${a.titulo}\n${a.preco} · ${a.loja}") }
                        }
                        if (parecidos.isNotEmpty() && !mostrarParecidos) {
                            TextButton(onClick = { mostrarParecidos = true }) { Text("Mostrar ${parecidos.size} parecidos escondidos") }
                        }
                        Text("Ou abra no navegador, sem gastar busca:")
                        Links.buscas(termo).forEach { (nome, pagina) ->
                            TextButton(onClick = { abrir(pagina) }, enabled = termo.isNotBlank()) { Text(nome) }
                        }
                    } else {
                        Text(produto.titulo, style = MaterialTheme.typography.titleSmall)
                        aviso?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        ofertas.forEach { o ->
                            OutlinedButton(
                                shape = RoundedCornerShape(12.dp),
                                onClick = { abrir(o.link) },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = o.link.isNotEmpty(),
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text("${Links.dinheiro(o.total)} · ${o.loja}")
                                    Text(o.frete, style = MaterialTheme.typography.bodySmall)
                                    if (o.condicao.isNotEmpty()) Text(o.condicao, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        proxima?.let { token ->
                            OutlinedButton(
                                onClick = {
                                    consultar({ Serp.lojas(applicationContext, produto.token, token) }) {
                                        ofertas = Serp.juntar(ofertas, it.ofertas)
                                        proxima = it.proxima
                                        paginas++
                                    }
                                },
                                enabled = !carregando && paginas < 5,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (carregando) "Buscando…" else "Ver mais lojas (gasta 1 busca)") }
                        }
                        if (ofertas.isNotEmpty()) {
                            val repetido = produto.id.isNotEmpty() && produto.id in monitorados
                            OutlinedTextField(
                                alvo, { alvo = it }, label = { Text("Preço-alvo (opcional)") }, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            )
                            Button(
                                onClick = {
                                    val melhor = ofertas.first()
                                    val item = Serp.Item(
                                        buscado, produto.id, produto.titulo, produto.token,
                                        melhor.loja, melhor.comFrete, melhor.link, paginas,
                                    )
                                    monitorar(
                                        Produto(
                                            nome = buscado, link = Serp.montar(item), alvo = valor!!,
                                            ultimo = melhor.total, menor = melhor.total, lidoEm = System.currentTimeMillis(),
                                        )
                                    )
                                },
                                enabled = valor != null && !repetido && !carregando,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (repetido) "Você já monitora este produto" else "Monitorar (${gasto(paginas)} por dia)") }
                        }
                        TextButton(onClick = { voltar() }) { Text("Voltar à lista") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onFechar) { Text("Fechar") } },
        )
    }

    @Composable
    private fun ChaveSerp(onFechar: () -> Unit, onSalvo: () -> Unit) {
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
                TextButton(enabled = chave.isNotBlank(), onClick = { Serp.salvarChave(this, chave); onSalvo() }) { Text("Salvar") }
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
    private fun Formulario(p: Produto, onFechar: () -> Unit, onSalvar: (nome: String, link: String?, alvo: Double) -> Unit) {
        var nome by remember(p) { mutableStateOf(p.nome) }
        var link by remember(p) { mutableStateOf(p.link) }
        var alvo by remember(p) {
            mutableStateOf(if (p.alvo > 0) String.format(Locale("pt", "BR"), "%.2f", p.alvo) else "")
        }
        // Link intocado (ou de item de busca): não é regravado, porque o app pode tê-lo convertido nesse meio-tempo.
        val intocado = p.id != 0L && link == p.link
        val linkOk = if (intocado) p.link else Links.extrair(link)
        val valor = if (alvo.isBlank()) 0.0 else Links.lerValor(alvo)
        AlertDialog(
            onDismissRequest = onFechar,
            title = { Text(if (p.id == 0L) "Novo produto" else "Editar produto") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(nome, { nome = it }, label = { Text("Nome") }, modifier = Modifier.fillMaxWidth())
                    if (!Serp.eh(p.link)) {
                        OutlinedTextField(link, { link = it }, label = { Text("Link do produto") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(
                        alvo, { alvo = it }, label = { Text("Preço-alvo (opcional)") }, modifier = Modifier.fillMaxWidth(),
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
                    onClick = { onSalvar(nome.trim(), if (intocado) null else linkOk, valor!!) },
                ) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = onFechar) { Text("Cancelar") } },
        )
    }
}
