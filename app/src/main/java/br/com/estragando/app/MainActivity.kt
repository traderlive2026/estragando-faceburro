package br.com.estragando.app

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private enum class Rede(
        val nome: String, val letra: String, val inicio: String, val cor: Int, val icone: Int, val desenho: Int,
        /** Endereços que continuam dentro do app; qualquer outro abre no navegador do celular. */
        val casa: List<String>,
    ) {
        ESTRAGANDO(
            "Estragando", "e", "https://www.instagram.com/", R.color.estragando, R.mipmap.ic_estragando, R.drawable.frente_estragando,
            listOf("instagram.com", "cdninstagram.com", "facebook.com", "fbcdn.net", "fbsbx.com", "meta.com"),
        ),
        FACEBURRO(
            "Faceburro", "f", "https://m.facebook.com/", R.color.faceburro, R.mipmap.ic_faceburro, R.drawable.frente_faceburro,
            listOf("facebook.com", "fb.com", "fb.me", "fb.watch", "messenger.com", "meta.com", "facebook.net", "fbcdn.net", "fbsbx.com", "instagram.com"),
        ),
        X(
            "X", "x", "https://x.com/", R.color.rede_x, R.mipmap.ic_estragando, R.drawable.frente_x,
            listOf("x.com", "twitter.com", "twimg.com"),
        ),
        YOUTUBE(
            "YouTube", "y", "https://m.youtube.com/", R.color.rede_youtube, R.mipmap.ic_estragando, R.drawable.frente_youtube,
            listOf("youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "accounts.google.com"),
        ),
    }

    private val telas = arrayOfNulls<WebView>(Rede.values().size)
    private val botoes = arrayOfNulls<View>(Rede.values().size)

    /** Último endereço de vídeo que cada tela pediu à internet (usado quando a página esconde o endereço). */
    private val capturado = arrayOfNulls<String>(Rede.values().size)
    private var atual = Rede.ESTRAGANDO
    private var videoTocando: String? = null

    /** Resoluções que a página ofereceu para o vídeo que está tocando: endereço e nome ("720p"), a maior primeiro. */
    private var opcoes: List<Pair<String, String>> = emptyList()
    private var agente = ""

    private lateinit var raiz: FrameLayout
    private lateinit var coluna: LinearLayout
    private lateinit var titulo: TextView
    private lateinit var miolo: FrameLayout
    private lateinit var progresso: ProgressBar
    private lateinit var baixar: TextView

    private var escolha: ValueCallback<Array<Uri>>? = null
    private var telaCheia: View? = null
    private var fimTelaCheia: WebChromeClient.CustomViewCallback? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        montarTela()
        CookieManager.getInstance().setAcceptCookie(true)
        val aviso = android.content.IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(fimDeDownload, aviso, RECEIVER_EXPORTED) else registerReceiver(fimDeDownload, aviso)
        // Só no pacote de teste (nunca no que é distribuído): deixa o Mac inspecionar as páginas.
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        val pedida = redeDoIcone(intent)
        val guardada = estado?.getString("rede")?.let { n -> Rede.values().firstOrNull { it.name == n } }
        Uso.abrir(this)
        mostrar(guardada ?: pedida ?: Rede.ESTRAGANDO)
        if (Uso.arroba == null) pedirArroba(primeiraVez = true) else procurarAtualizacao(porPedido = false)
        abrirEndereco(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        redeDoIcone(intent)?.let { if (it != atual) mostrar(it) }
        abrirEndereco(intent)
    }

    override fun onSaveInstanceState(estado: Bundle) {
        super.onSaveInstanceState(estado)
        estado.putString("rede", atual.name)
    }

    /** Um endereço do Instagram ou do Facebook entregue junto com o ícone abre direto nele. */
    private fun abrirEndereco(i: Intent?) {
        val u = i?.data ?: return
        if (u.scheme == "https" && daCasa(u, atual)) telas[atual.ordinal]?.loadUrl(u.toString())
    }

    /** Cada ícone da tela do celular abre a sua rede. */
    private fun redeDoIcone(i: Intent?): Rede? {
        val nome = i?.component?.className ?: return null
        return when {
            nome.endsWith(".Faceburro") -> Rede.FACEBURRO
            nome.endsWith(".Estragando") -> Rede.ESTRAGANDO
            else -> null
        }
    }

    // ---------------------------------------------------------------- tela

    private fun montarTela() {
        raiz = FrameLayout(this)
        coluna = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, 0, 0)
        }
        titulo = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 18f; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { telas[atual.ordinal]?.reload() }
            setOnLongClickListener { telas[atual.ordinal]?.loadUrl(atual.inicio); true }
        }
        barra.addView(titulo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Um ícone para cada rede; o da rede aberta fica aceso.
        for (rede in Rede.values()) {
            val caixa = FrameLayout(this).apply {
                contentDescription = rede.nome
                setOnClickListener { mostrar(rede) }
                addView(ImageView(this@MainActivity).apply { setImageResource(rede.desenho); scaleX = 1.9f; scaleY = 1.9f })
            }
            botoes[rede.ordinal] = caixa
            barra.addView(caixa, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(4) })
        }
        val pontinhos = TextView(this).apply {
            text = "⋮"; setTextColor(Color.WHITE); textSize = 24f; gravity = Gravity.CENTER
            contentDescription = "Mais opções"
            setOnClickListener { abrirMenu(it) }
        }
        barra.addView(pontinhos, LinearLayout.LayoutParams(dp(40), dp(46)))
        coluna.addView(barra, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))

        val noite = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        miolo = FrameLayout(this).apply { setBackgroundColor(if (noite) Color.BLACK else Color.WHITE) }
        progresso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        baixar = TextView(this).apply {
            text = "⬇  Baixar vídeo"
            setTextColor(Color.WHITE); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(18), 0, dp(18), 0)
            elevation = dp(6).toFloat()
            visibility = View.GONE
            setOnClickListener { baixarVideo() }
        }
        miolo.addView(progresso, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP))
        miolo.addView(
            baixar,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(76)
            },
        )
        coluna.addView(miolo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        raiz.addView(coluna, FrameLayout.LayoutParams(-1, -1))
        setContentView(raiz)

        // No Android 15 em diante o app ocupa a tela inteira: deixa espaço para o relógio, os botões e o teclado.
        if (Build.VERSION.SDK_INT >= 30) {
            raiz.setOnApplyWindowInsetsListener { _, w ->
                val b = w.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val t = w.getInsets(WindowInsets.Type.ime())
                coluna.setPadding(b.left, b.top, b.right, maxOf(b.bottom, t.bottom))
                w
            }
        }
    }

    private fun mostrar(rede: Rede) {
        val antes = telas[atual.ordinal]
        if (rede != atual) { contar(); antes?.let { it.onPause(); it.visibility = View.GONE } }
        atual = rede
        Uso.somar(rede.letra, 0, abertura = true)
        val cor = getColor(rede.cor)
        coluna.setBackgroundColor(cor)
        @Suppress("DEPRECATION")
        run { window.statusBarColor = cor; window.navigationBarColor = cor }
        titulo.text = rede.nome
        for (r in Rede.values()) botoes[r.ordinal]?.apply {
            alpha = if (r == rede) 1f else 0.55f
            background = if (r == rede) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x40FFFFFF) } else null
        }
        baixar.background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(cor) }
        @Suppress("DEPRECATION")
        setTaskDescription(ActivityManager.TaskDescription(rede.nome, rede.icone))
        esconderBaixar()

        val tela = telas[rede.ordinal] ?: criarTela(rede).also {
            telas[rede.ordinal] = it
            miolo.addView(it, 0, FrameLayout.LayoutParams(-1, -1))
            it.loadUrl(rede.inicio)
        }
        tela.visibility = View.VISIBLE
        tela.onResume()
        tela.requestFocus()
        progresso.visibility = if (tela.progress in 1..99) View.VISIBLE else View.GONE
    }

    // ---------------------------------------------------------------- navegador

    private fun criarTela(rede: Rede): WebView {
        val w = WebView(this)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
            // A letra das páginas não cresce com a "letra grande" do celular: nas telas de entrada do
            // Facebook e do Instagram as caixas têm altura fixa e a letra maior ficava cortada.
            textZoom = 100
            // Segurança: a página não lê arquivos do celular, não pede localização e só usa conexão protegida.
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            // Apresenta-se como um navegador comum de celular, para os sites entregarem a versão completa.
            agente = userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
            userAgentString = agente
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.isVerticalScrollBarEnabled = false
        w.overScrollMode = View.OVER_SCROLL_NEVER
        w.addJavascriptInterface(Ponte(rede), "EF")
        w.webViewClient = Cliente(rede)
        w.webChromeClient = Cromo(rede)
        return w
    }

    private inner class Cliente(val rede: Rede) : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, p: WebResourceRequest): Boolean {
            val u = p.url
            val esquema = u.scheme?.lowercase()
            if (esquema == "http") return true // sem cadeado, não abre
            if (esquema == "https") {
                if (!p.isForMainFrame || daCasa(u, rede)) return false
                abrirFora(u)
                return true
            }
            // "mailto:" e "tel:" abrem o app certo; o resto (chamar o app oficial, lojas) é ignorado.
            if (esquema == "mailto" || esquema == "tel") abrirFora(u)
            return true
        }

        override fun shouldInterceptRequest(v: WebView, p: WebResourceRequest): WebResourceResponse? {
            val host = p.url.host?.lowercase() ?: return null
            val caminho = p.url.path.orEmpty()
            val anuncioDoYoutube = host.endsWith("youtube.com") && CAMINHOS_DE_ANUNCIO.any { caminho.startsWith(it) }
            if (anuncioDoYoutube || PROPAGANDA.any { host == it || host.endsWith(".$it") }) {
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            if ((host.endsWith("fbcdn.net") || host.endsWith("cdninstagram.com")) && p.url.path?.contains(".mp4") == true) {
                if (!soAudio(p.url)) capturado[rede.ordinal] = semPedaco(p.url.toString())
            }
            return null
        }

        private var recursos = 0

        // No X, o leitor de resoluções precisa entrar antes de a página pedir a lista de publicações.
        override fun onLoadResource(v: WebView, url: String?) {
            if (rede == Rede.X && recursos++ < 25) v.evaluateJavascript(GANCHO_X, null)
            if (rede == Rede.YOUTUBE && recursos++ < 40) v.evaluateJavascript(GANCHO_Y, null)
        }

        override fun onPageStarted(v: WebView, url: String?, icone: Bitmap?) {
            recursos = 0
            if (rede == Rede.YOUTUBE) v.evaluateJavascript(GANCHO_Y, null)
            if (rede == atual) esconderBaixar()
        }

        override fun onPageCommitVisible(v: WebView, url: String?) {
            if (rede == Rede.YOUTUBE) v.evaluateJavascript(GANCHO_Y, null)
            v.evaluateJavascript(ROTEIRO, null)
        }
        override fun onPageFinished(v: WebView, url: String?) = v.evaluateJavascript(ROTEIRO, null)

        override fun onReceivedError(v: WebView, p: WebResourceRequest, e: WebResourceError) {
            if (!p.isForMainFrame) return
            v.loadDataWithBaseURL(
                p.url.toString(),
                "<meta name=viewport content='width=device-width'><body style='font:18px sans-serif;text-align:center;padding:25% 24px;color:#777'>" +
                    "<p style='font-size:46px;margin:0'>📡</p><p>Sem conexão com a internet.</p>" +
                    "<p>Toque no nome <b>${rede.nome}</b> no alto da tela para tentar de novo.</p>",
                "text/html", "utf-8", p.url.toString(),
            )
        }
    }

    private inner class Cromo(val rede: Rede) : WebChromeClient() {
        override fun onProgressChanged(v: WebView, n: Int) {
            if (rede != atual) return
            progresso.progress = n
            progresso.visibility = if (n in 1..99) View.VISIBLE else View.GONE
        }

        // Escolher foto ou vídeo do celular para publicar.
        override fun onShowFileChooser(v: WebView, volta: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
            escolha?.onReceiveValue(null)
            escolha = volta
            val tipos = p.acceptTypes.filter { it.contains('/') }.toTypedArray()
            val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (tipos.size == 1) tipos[0] else "*/*")
            if (tipos.size > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, tipos)
            if (p.mode == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            return try {
                startActivityForResult(i, 1); true
            } catch (e: Exception) {
                escolha = null; false
            }
        }

        // Vídeo em tela cheia.
        override fun onShowCustomView(view: View, fim: CustomViewCallback) {
            if (telaCheia != null) { fim.onCustomViewHidden(); return }
            telaCheia = view; fimTelaCheia = fim
            view.setBackgroundColor(Color.BLACK)
            raiz.addView(view, FrameLayout.LayoutParams(-1, -1))
            coluna.visibility = View.GONE
            if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
        }

        override fun onHideCustomView() = sairDaTelaCheia()
    }

    private fun sairDaTelaCheia() {
        val v = telaCheia ?: return
        raiz.removeView(v)
        telaCheia = null
        coluna.visibility = View.VISIBLE
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.systemBars())
        fimTelaCheia?.onCustomViewHidden()
        fimTelaCheia = null
    }

    private fun daCasa(u: Uri, rede: Rede): Boolean {
        val h = u.host?.lowercase() ?: return false
        if (h == "l.instagram.com" || h == "l.facebook.com" || h == "lm.facebook.com" || h == "t.co") return false
        return rede.casa.any { h == it || h.endsWith(".$it") }
    }

    private fun abrirFora(u: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- baixar vídeo

    /** A página avisa quando um vídeo começa ou para de tocar. */
    private inner class Ponte(val rede: Rede) {
        @JavascriptInterface
        fun tocando(endereco: String?, resolucoes: String?) = runOnUiThread {
            if (rede != atual) return@runOnUiThread
            videoTocando = endereco
            opcoes = try {
                val lista = JSONArray(resolucoes.orEmpty().ifEmpty { "[]" })
                List(lista.length()) { lista.getJSONArray(it).let { par -> par.getString(0) to par.getString(1) } }
            } catch (_: Exception) {
                emptyList()
            }
            baixar.removeCallbacks(somir)
            baixar.visibility = View.VISIBLE
        }

        @JavascriptInterface
        fun parou() = runOnUiThread {
            if (rede != atual) return@runOnUiThread
            // Fica mais um pouco na tela, para dar tempo de tocar no botão depois de pausar.
            baixar.removeCallbacks(somir)
            baixar.postDelayed(somir, 6000)
        }
    }

    private val somir = Runnable { baixar.visibility = View.GONE }

    private fun esconderBaixar() {
        baixar.removeCallbacks(somir)
        baixar.visibility = View.GONE
        videoTocando = null
        opcoes = emptyList()
    }

    private fun baixarVideo() {
        if (atual == Rede.YOUTUBE) { baixarDoYoutube(); return }
        val direto = videoTocando?.takeIf { it.startsWith("https://") }
        val lista = opcoes.ifEmpty { listOfNotNull((direto ?: capturado[atual.ordinal])?.let { it to "" }) }.filter { podeBaixar(it.first) }
        if (lista.isEmpty()) {
            aviso("Ainda não deu para pegar este vídeo. Deixe tocar um pouco e toque de novo.")
            return
        }
        if (lista.size == 1) { baixar(lista[0]); return }
        // Mais de uma resolução: a maior já vem marcada.
        var escolhida = 0
        AlertDialog.Builder(this)
            .setTitle("Baixar em qual resolução?")
            .setSingleChoiceItems(lista.mapIndexed { i, o -> if (i == 0) "${o.second} (a maior)" else o.second }.toTypedArray(), 0) { _, i -> escolhida = i }
            .setPositiveButton("Baixar") { _, _ -> baixar(lista[escolhida]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private var baixandoDoYoutube = false

    /** No YouTube o app pergunta as resoluções, baixa a escolhida e salva em Downloads/YouTube. */
    private fun baixarDoYoutube() {
        if (Baixador.ativo) { acompanharDownload(); return }
        if (baixandoDoYoutube) return
        val id = Youtube.idDoVideo(telas[atual.ordinal]?.url)
        if (id == null) android.util.Log.w("EF", "youtube sem id: ${telas[atual.ordinal]?.url}")
        if (id == null) { aviso("Abra o vídeo para baixar."); return }
        baixandoDoYoutube = true
        aviso("Procurando as resoluções…")
        val tela = telas[atual.ordinal]
        if (tela == null) { baixandoDoYoutube = false; return }
        tela.evaluateJavascript("(function(){try{return (window.ytcfg&&ytcfg.get('VISITOR_DATA'))||''}catch(e){return ''}})()") { r ->
        val daPagina = r?.trim('"')?.replace("\\u003d", "=")?.takeIf { it.isNotEmpty() && it != "null" }
        Thread {
            val achado = try { Youtube.opcoes(id) } catch (e: Exception) { android.util.Log.w("EF", "youtube $id: $e"); null }
            runOnUiThread {
                baixandoDoYoutube = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (achado == null) { aviso("O YouTube não liberou este vídeo para baixar agora. Tente outro vídeo ou tente mais tarde."); return@runOnUiThread }
                val (titulo, lista) = achado
                var escolhida = 0
                val nomes = lista.mapIndexed { i, o ->
                    val mega = if (o.tamanho > 0) "  ·  ${maxOf(1, o.tamanho / 1048576)} MB" else ""
                    (if (i == 0) "${o.nome} (a maior)" else o.nome) + mega
                }
                AlertDialog.Builder(this)
                    .setTitle("Baixar em qual resolução?")
                    .setSingleChoiceItems(nomes.toTypedArray(), 0) { _, i -> escolhida = i }
                    .setPositiveButton("Baixar") { _, _ -> buscarDoYoutube(lista[escolhida], titulo) }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }.start()
        }
    }

    private fun buscarDoYoutube(opcao: Youtube.Opcao, titulo: String) {
        if (Baixador.ativo) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 9)
        }
        Baixador.comecar(applicationContext, opcao, titulo)
        acompanharDownload()
    }

    private var janelaDoDownload: AlertDialog? = null

    /** Mostra o andamento do download que o Baixador está fazendo; fechar a janela não interrompe nada. */
    private fun acompanharDownload() {
        if (janelaDoDownload?.isShowing == true || (!Baixador.ativo && Baixador.fim == null)) return
        val janela = AlertDialog.Builder(this)
            .setTitle("Baixando do YouTube")
            .setMessage("0%")
            .setPositiveButton("Esconder", null)
            .setNegativeButton("Cancelar") { _, _ -> Baixador.parar.set(true) }
            .show()
        janelaDoDownload = janela
        val olhar = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                if (Baixador.ativo) {
                    val n = Baixador.andamento
                    if (janela.isShowing) janela.setMessage((if (n >= 90) "$n%  ·  juntando imagem e som" else "$n%") + "\n\nPode sair do app: o download continua e aparece nas notificações.")
                    miolo.postDelayed(this, 400)
                } else {
                    try { if (janela.isShowing) janela.dismiss() } catch (_: Exception) {}
                    janelaDoDownload = null
                    Baixador.fim?.let { aviso(it); Baixador.fim = null }
                }
            }
        }
        miolo.post(olhar)
    }

    /** Quando um download do Estragando, do Faceburro ou do X falha, diz o motivo em vez de falhar calado. */
    private val fimDeDownload = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            val id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
            if (id !in meusDownloads) return
            meusDownloads.remove(id)
            try {
                getSystemService(DownloadManager::class.java).query(DownloadManager.Query().setFilterById(id))?.use { r ->
                    if (r.moveToFirst() && r.getInt(r.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_FAILED) {
                        val motivo = r.getInt(r.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        aviso("O download falhou (motivo $motivo). Deixe o vídeo tocar um pouco e tente de novo.")
                    }
                }
            } catch (_: Exception) {
            }
        }
    }
    private val meusDownloads = HashSet<Long>()

    private fun podeBaixar(endereco: String): Boolean {
        val u = Uri.parse(endereco)
        val host = u.host?.lowercase() ?: return false
        return u.scheme == "https" && SERVIDORES_DE_VIDEO.any { host == it || host.endsWith(".$it") }
    }

    private fun baixar(opcao: Pair<String, String>) {
        val (endereco, resolucao) = opcao
        try {
            val quando = SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date())
            val nome = "${atual.nome}-$quando${if (resolucao.isEmpty()) "" else "-$resolucao"}.mp4"
            val pedido = DownloadManager.Request(Uri.parse(endereco))
                .addRequestHeader("User-Agent", agente)
                .addRequestHeader("Referer", atual.inicio)
                .setTitle(nome)
                .setDescription("Vídeo do ${atual.nome}")
                .setMimeType("video/mp4")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "${atual.nome}/$nome")
            CookieManager.getInstance().getCookie(endereco)?.let { pedido.addRequestHeader("Cookie", it) }
            meusDownloads.add(getSystemService(DownloadManager::class.java).enqueue(pedido))
            aviso("Baixando… o vídeo vai para Downloads, pasta ${atual.nome}.")
        } catch (e: Exception) {
            aviso("Não foi possível baixar este vídeo.")
        }
    }

    private fun aviso(texto: String) = Toast.makeText(this, texto, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- ciclo de vida

    override fun onActivityResult(codigo: Int, resultado: Int, dados: Intent?) {
        if (codigo != 1) return super.onActivityResult(codigo, resultado, dados)
        var escolhidos: Array<Uri>? = null
        if (resultado == RESULT_OK && dados != null) {
            val varios = dados.clipData
            escolhidos = if (varios != null) Array(varios.itemCount) { varios.getItemAt(it).uri } else dados.data?.let { arrayOf(it) }
        }
        escolha?.onReceiveValue(escolhidos)
        escolha = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (telaCheia != null) return sairDaTelaCheia()
        val tela = telas[atual.ordinal]
        if (tela != null && tela.canGoBack()) tela.goBack() else moveTaskToBack(true)
    }

    override fun onResume() {
        super.onResume()
        telas[atual.ordinal]?.onResume()
        desde = SystemClock.elapsedRealtime()
        acompanharDownload()
        raiz.postDelayed(relogio, 60_000)
    }

    override fun onPause() {
        raiz.removeCallbacks(relogio)
        contar()
        desde = 0
        Uso.enviar()
        telas[atual.ordinal]?.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        acertarIcone()
    }

    /**
     * Um ícone só na tela do celular: ele se chama Estragando ou Faceburro, conforme a rede em uso.
     * A troca é feita quando o app sai da tela, para não atrapalhar quem está usando.
     */
    private fun acertarIcone() {
        try {
            val pm = packageManager
            // Primeiro liga o ícone certo, depois desliga o outro: nunca fica sem nenhum.
            // X e YouTube não têm ícone próprio: fica o da última das duas primeiras redes.
            val certa = if (atual == Rede.FACEBURRO) Rede.FACEBURRO else if (atual == Rede.ESTRAGANDO) Rede.ESTRAGANDO else return
            val outra = if (certa == Rede.ESTRAGANDO) Rede.FACEBURRO else Rede.ESTRAGANDO
            for (rede in listOf(certa, outra)) {
                val nome = ComponentName(this, "$packageName.${rede.nome}")
                val quer = if (rede == certa) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                if (pm.getComponentEnabledSetting(nome) != quer) pm.setComponentEnabledSetting(nome, quer, PackageManager.DONT_KILL_APP)
            }
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- tempo de uso

    private var desde = 0L
    private var voltas = 0

    /** Soma o tempo em que o app ficou na tela desde a última contagem. */
    private fun contar() {
        if (desde == 0L) return
        val segundos = (SystemClock.elapsedRealtime() - desde) / 1000
        if (segundos > 0) { Uso.somar(atual.letra, segundos, abertura = false); desde += segundos * 1000 }
    }

    private val relogio = object : Runnable {
        override fun run() {
            contar()
            if (++voltas % 5 == 0) Uso.enviar()
            raiz.postDelayed(this, 60_000)
        }
    }

    // ---------------------------------------------------------------- menu, @ e atualização

    private fun abrirMenu(ancora: View) {
        val m = PopupMenu(this, ancora)
        m.menu.add(0, 1, 0, "Recarregar a página")
        m.menu.add(0, 2, 0, "Ir para o começo")
        m.menu.add(0, 3, 0, "Procurar atualização (versão ${BuildConfig.VERSION_NAME})")
        m.menu.add(0, 4, 0, "Meu @ e privacidade")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> telas[atual.ordinal]?.reload()
                2 -> telas[atual.ordinal]?.loadUrl(atual.inicio)
                3 -> procurarAtualizacao(porPedido = true)
                4 -> pedirArroba(primeiraVez = false)
            }
            true
        }
        m.show()
    }

    /** Na primeira vez, explica o que o app registra e pede o @ da pessoa. */
    private fun pedirArroba(primeiraVez: Boolean) {
        val campo = EditText(this).apply {
            hint = "seu @ do Instagram"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(Uso.arroba ?: "")
        }
        val caixa = FrameLayout(this).apply { setPadding(dp(22), dp(4), dp(22), 0); addView(campo) }
        val janela = AlertDialog.Builder(this)
            .setTitle(if (primeiraVez) "Antes de começar" else "Meu @ e privacidade")
            .setMessage(
                "Este app foi feito por um amigo. Ele não é do Instagram, do Facebook, do X nem do YouTube.\n\n" +
                    "• Você entra com a sua conta nas páginas oficiais. O app não vê nem guarda a sua senha.\n" +
                    "• O dono do app vê num painel o seu @ e quanto tempo você usou o app.\n" +
                    "• O que você vê, curte ou escreve não é registrado.",
            )
            .setView(caixa)
            .setCancelable(!primeiraVez)
            .setPositiveButton(if (primeiraVez) "Concordo e entrar" else "Salvar", null)
            .setNegativeButton(if (primeiraVez) "Sair" else "Fechar") { _, _ -> if (primeiraVez) finish() }
            .create()
        janela.setOnShowListener {
            janela.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a = campo.text.toString().trim().removePrefix("@").lowercase()
                if (!Uso.valido(a)) { campo.error = "Escreva o seu @, só letras, números, ponto e _"; return@setOnClickListener }
                Uso.arroba = a
                janela.dismiss()
                if (primeiraVez) procurarAtualizacao(porPedido = false)
            }
        }
        janela.show()
    }

    private fun procurarAtualizacao(porPedido: Boolean) {
        val guarda = getSharedPreferences("app", 0)
        val agora = System.currentTimeMillis()
        // Sozinho, só pergunta uma vez por dia.
        if (!porPedido && agora - guarda.getLong("conferiu", 0) < 24 * 3600_000L) return
        if (porPedido) aviso("Procurando…")
        Updater.check { nova, alcancou ->
            if (isFinishing || isDestroyed) return@check
            if (alcancou) guarda.edit().putLong("conferiu", agora).apply()
            when {
                nova != null -> AlertDialog.Builder(this)
                    .setTitle("Versão nova: ${nova.version}")
                    .setMessage("Você está com a ${BuildConfig.VERSION_NAME}. Quer atualizar agora? O seu login continua guardado.")
                    .setPositiveButton("Atualizar agora") { _, _ ->
                        aviso("Baixando a versão nova…")
                        Updater.install(this, nova) { erro -> if (erro.isNotEmpty()) aviso(erro) }
                    }
                    .setNegativeButton("Depois", null)
                    .show()
                porPedido -> aviso(if (alcancou) "Você já está com a versão mais nova." else "Não consegui consultar. Verifique a internet.")
            }
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(fimDeDownload) } catch (_: Exception) {}
        telas.forEach { it?.let { w -> miolo.removeView(w); w.destroy() } }
        super.onDestroy()
    }

    private companion object {
        /** De onde o app aceita baixar vídeo. */
        val SERVIDORES_DE_VIDEO = listOf("fbcdn.net", "cdninstagram.com", "twimg.com")

        /** Servidores de propaganda e de rastreio: o app nem chega a pedir nada a eles. */
        val PROPAGANDA = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
            "googletagmanager.com", "google-analytics.com", "adnxs.com", "adsrvr.org", "amazon-adsystem.com",
            "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "scorecardresearch.com", "moatads.com",
            "an.facebook.com", "atdmt.com", "atlassolutions.com", "adservice.google.com", "2mdn.net", "ads.youtube.com",
        )

        /** Endereços do próprio YouTube que só servem para anúncio. */
        val CAMINHOS_DE_ANUNCIO = listOf("/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info", "/youtubei/v1/player/ad_break")

        /** Os vídeos longos vêm em duas partes, imagem e som; a parte só de som não serve para baixar. */
        fun soAudio(u: Uri): Boolean = try {
            val efg = u.getQueryParameter("efg") ?: ""
            String(Base64.decode(efg, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)).contains("audio", true)
        } catch (_: Exception) {
            false
        }

        /** Tira do endereço o pedido de "só um pedaço", para vir o vídeo inteiro. */
        fun semPedaco(endereco: String) =
            endereco.replace(Regex("(?<=[?&])(bytestart|byteend)=\\d+&?"), "").trimEnd('&', '?')

        /** Roda dentro da página: esconde as publicações patrocinadas e avisa quando um vídeo toca. */
        const val ROTEIRO = """
(function () {
  if (window.__ef) return; window.__ef = 1;
  var PATROCINADO = /^(patrocinado|sponsored|publicidade|anúncio|anuncio|propaganda|promovido|promoted|ad)$/i;
  var CAIXAS = 'article, div[role="article"], div[data-tracking-duration-id], div[data-pagelet^="FeedUnit"]';
  function limpar() {
    var caixas = document.querySelectorAll(CAIXAS);
    for (var i = 0; i < caixas.length; i++) {
      var c = caixas[i];
      if (c.__efVisto === c.childElementCount) continue;
      c.__efVisto = c.childElementCount;
      var textos = c.querySelectorAll('span, a, div[role="button"]');
      for (var j = 0; j < textos.length; j++) {
        var t = textos[j];
        if (t.childElementCount) continue;
        var s = (t.textContent || '').trim();
        if (s.length > 1 && s.length < 14 && PATROCINADO.test(s)) { c.style.display = 'none'; break; }
      }
    }
  }
  var espera = 0;
  function agendar() { if (!espera) espera = setTimeout(function () { espera = 0; limpar(); }, 350); }
  new MutationObserver(agendar).observe(document.documentElement, { childList: true, subtree: true });
  limpar();

  // Tira os convites para abrir ou baixar o app oficial.
  var CONVITE = /^(abrir (o )?(app|aplicativo|instagram|facebook|x)|open (the )?(app|instagram|facebook|x)|usar o (app|aplicativo)|use the app)$/i;
  var FAIXA = /^(baixe o facebook para android|get facebook for android)/i;
  function sumir(e) { e.style.setProperty('display', 'none', 'important'); }
  function convites() {
    var bs = document.querySelectorAll('[role="button"], a, button, .native-text');
    for (var i = 0; i < bs.length; i++) {
      var b = bs[i];
      if (b.__efConvite) continue;
      var s = (b.textContent || '').trim();
      if (!s || s.length > 70) continue;
      var faixa = FAIXA.test(s);
      if (!faixa && !CONVITE.test(s)) continue;
      b.__efConvite = 1;
      // Faixa presa no pé da tela: some inteira. Em outro lugar, some só o botão (ou a linha da faixa).
      var alvo = b, preso = null;
      for (var p = b; p && p !== document.body; p = p.parentElement) {
        if (getComputedStyle(p).position === 'fixed') { preso = p; break; }
      }
      var janela = b.closest('[role="dialog"]');
      if (janela && /^https:\/\/(x|twitter)\.com\//.test(location.href)) {
        // No X o convite vem numa janela por cima da página: some a janela inteira.
        // Fecha pelo botão dela mesma, para a página voltar a rolar. Nunca esconde mais do que a janela.
        var fechar = null, c = janela;
        for (var n = 0; n < 4 && c && c !== document.body && !fechar; n++, c = c.parentElement) {
          fechar = c.querySelector('[aria-label="Dismiss"], [aria-label="Dispensar"], [aria-label="Close"], [aria-label="Fechar"], [data-testid="app-bar-close"]');
        }
        b.__efConvite = 0;
        if (fechar) { fechar.click(); continue; }
        b.__efConvite = 1;
        alvo = janela;
      } else if (preso) {
        var r = preso.getBoundingClientRect();
        if (r.top > innerHeight / 2 && r.height < innerHeight * 0.3) alvo = preso;
      } else if (faixa) {
        while (alvo.parentElement && alvo.parentElement !== document.body && alvo.parentElement.getBoundingClientRect().height <= 90) alvo = alvo.parentElement;
      }
      sumir(alvo);
    }
  }
  var espera2 = 0;
  new MutationObserver(function () { if (!espera2) espera2 = setTimeout(function () { espera2 = 0; convites(); }, 400); })
    .observe(document.documentElement, { childList: true, subtree: true });
  convites();

  function eVideo(e) { return e.target && e.target.tagName === 'VIDEO'; }
  function tocou(v) {
    try {
      var ops = '';
      if (window.__efVideos) {
        var m = window.__efVideos, l = m[window.__efChave(v.poster || '')];
        if (!l) { var ks = Object.keys(m); if (ks.length === 1) l = m[ks[0]]; }
        if (l) ops = JSON.stringify(l.map(function (x) { return [x.u, x.a ? x.a + 'p' : 'vídeo']; }));
      }
      EF.tocando(v.currentSrc || v.src || '', ops);
    } catch (x) {}
  }
  document.addEventListener('playing', function (e) { if (eVideo(e)) tocou(e.target); }, true);
  document.addEventListener('pause', function (e) { if (eVideo(e)) try { EF.parou(); } catch (x) {} }, true);
  document.addEventListener('ended', function (e) { if (eVideo(e)) try { EF.parou(); } catch (x) {} }, true);
  var vs = document.querySelectorAll('video');
  for (var k = 0; k < vs.length; k++) if (!vs[k].paused) tocou(vs[k]);
})();
"""

        /** Roda no X antes de tudo: anota as resoluções de cada vídeo que a página recebe. */
        /** Roda no YouTube antes de tudo: tira os anúncios, esconde os blocos e pula o que sobrar. */
        const val GANCHO_Y = """
(function () {
  if (window.__efY) return; window.__efY = 1;
  // 1. Tira os anúncios da resposta do YouTube antes de o player ler (mesma ideia dos bloqueadores).
  var CAMPOS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams'];
  function podar(o) {
    try {
      if (!o || typeof o !== 'object') return o;
      for (var i = 0; i < CAMPOS.length; i++) if (CAMPOS[i] in o) delete o[CAMPOS[i]];
      if (o.playerResponse && typeof o.playerResponse === 'object') podar(o.playerResponse);
      if (Array.isArray(o)) for (var j = 0; j < o.length && j < 8; j++) if (o[j] && (o[j].playerResponse || o[j].adPlacements)) podar(o[j]);
    } catch (e) {}
    return o;
  }
  var ler = JSON.parse;
  JSON.parse = function () { return podar(ler.apply(this, arguments)); };
  try {
    var rj = Response.prototype.json;
    Response.prototype.json = function () { return rj.apply(this, arguments).then(podar); };
  } catch (e) {}
  try {
    var guardado = podar(window.ytInitialPlayerResponse);
    Object.defineProperty(window, 'ytInitialPlayerResponse', {
      configurable: true, get: function () { return guardado; }, set: function (n) { guardado = podar(n); }
    });
  } catch (e) {}
  // 2. Some com os blocos de anúncio das listas.
  var css = 'ad-slot-renderer,ytm-ad-slot-renderer,ytm-promoted-sponsored-ads-renderer,ytm-promoted-video-renderer,' +
    'ytm-companion-ad-renderer,ytm-companion-slot,ytm-in-feed-ad-layout-renderer,ytm-display-ad-renderer,' +
    'ytm-banner-promo-renderer,ytm-statement-banner-renderer,ytm-mealbar-promo-renderer,.ytp-ad-overlay-container,' +
    '.ytp-ad-module,.video-ads,#player-ads,#masthead-ad,ytd-ad-slot-renderer,' +
    'ytm-rich-item-renderer:has(ad-slot-renderer),ytm-item-section-renderer:has(> lazy-list > ad-slot-renderer),' +
    'ytm-reel-player-overlay-renderer:has(.badge-style-type-ad){display:none !important}';
  function estilo() {
    if (document.getElementById('ef-sem-anuncio') || !document.documentElement) return;
    var s = document.createElement('style'); s.id = 'ef-sem-anuncio'; s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
  }
  // 3. Se mesmo assim um anúncio começar a tocar, pula na hora, sem som.
  var calei = false;
  function pular() {
    estilo();
    var p = document.querySelector('.ad-showing, .ad-interrupting');
    var v = document.querySelector('video');
    if (!p) { if (calei && v) { v.muted = false; calei = false; } return; }
    if (v) {
      if (!v.muted) { v.muted = true; calei = true; }
      if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.2) v.currentTime = v.duration;
    }
    var b = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytp-ad-skip-button-container button, .ytp-ad-skip-button-slot button');
    if (b) b.click();
  }
  setInterval(pular, 250);
  window.__efYpulou = pular;
})();
"""

        const val GANCHO_X = """
(function () {
  if (window.__efX) return; window.__efX = 1;
  var mapa = window.__efVideos = {};
  function chave(u) { var m = /twimg\.com\/([^?]+?)(\.[a-z0-9]+)?(\?|$)/i.exec(u || ''); return m ? m[1] : ''; }
  function andar(o, n) {
    if (!o || typeof o !== 'object' || n > 40) return;
    if (o.video_info && o.video_info.variants && o.media_url_https) {
      var vs = [];
      o.video_info.variants.forEach(function (v) {
        if (v.content_type !== 'video/mp4' || !v.url) return;
        var r = /\/(\d+)x(\d+)\//.exec(v.url);
        vs.push({ u: v.url, a: r ? Math.min(+r[1], +r[2]) : 0, b: v.bitrate || 0 });
      });
      vs.sort(function (x, y) { return y.b - x.b; });
      if (vs.length) mapa[chave(o.media_url_https)] = vs;
    }
    for (var k in o) if (o[k] && typeof o[k] === 'object') andar(o[k], n + 1);
  }
  function ler(t) { if (t && t.length > 200 && t.indexOf('video_info') > 0) { try { andar(JSON.parse(t), 0); } catch (e) {} } }
  var abrir = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function () {
    this.addEventListener('load', function () { try { if (!this.responseType || this.responseType === 'text') ler(this.responseText); } catch (e) {} });
    return abrir.apply(this, arguments);
  };
  var busca = window.fetch;
  if (busca) window.fetch = function () {
    return busca.apply(this, arguments).then(function (r) {
      try { if (/json/.test(r.headers.get('content-type') || '')) r.clone().text().then(ler, function () {}); } catch (e) {}
      return r;
    });
  };
  window.__efChave = chave;
})();
"""
    }
}
