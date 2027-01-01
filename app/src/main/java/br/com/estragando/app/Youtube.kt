package br.com.estragando.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import org.schabi.newpipe.extractor.MediaFormat as Formato
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.zip.GZIPInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

/**
 * Baixa vídeos do YouTube.
 *
 * A página do YouTube não mostra o endereço dos arquivos, então o app usa o motor do NewPipe (código aberto)
 * para perguntar ao próprio YouTube, sem conta e sem cookies, quais arquivos existem para o vídeo. Nas resoluções altas a imagem e o som
 * vêm em arquivos separados; o app baixa os dois e junta num mp4, sem converter nada.
 */
object Youtube {

    class Opcao(val nome: String, val video: String, val audio: String?, val tamanhoVideo: Long, val tamanhoAudio: Long, val agente: String) {
        val tamanho get() = tamanhoVideo + tamanhoAudio
    }

    class Cancelado : IOException("cancelado")

    private const val PEDACO = 2L * 1024 * 1024
    private const val CONEXOES = 6
    private val ID = Regex("[A-Za-z0-9_-]{11}")
    private const val AGENTE = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    /** Faz os pedidos de internet para o motor, sem conta e sem cookies. */
    private object Rede : Downloader() {
        override fun execute(pedido: Request): Response {
            val c = URL(pedido.url()).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15000; c.readTimeout = 25000
                c.requestMethod = pedido.httpMethod()
                c.setRequestProperty("User-Agent", AGENTE)
                for ((nome, valores) in pedido.headers()) {
                    c.setRequestProperty(nome, valores.firstOrNull() ?: continue)
                    valores.drop(1).forEach { c.addRequestProperty(nome, it) }
                }
                pedido.dataToSend()?.let { dados -> c.doOutput = true; c.outputStream.use { it.write(dados) } }
                val codigo = c.responseCode
                if (codigo == 429) throw ReCaptchaException("o YouTube pediu confirmação", pedido.url())
                val entrada = (if (codigo >= 400) c.errorStream else c.inputStream)
                val bruto = entrada?.let { e -> if (c.contentEncoding.equals("gzip", true)) GZIPInputStream(e) else e }
                val corpo = bruto?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                val cabecalhos = c.headerFields.filterKeys { it != null }
                return Response(codigo, c.responseMessage.orEmpty(), cabecalhos, corpo, c.url.toString())
            } finally {
                c.disconnect()
            }
        }
    }

    private var ligado = false

    /** O código do vídeo que está aberto, ou null se a página não é de um vídeo. */
    fun idDoVideo(endereco: String?): String? {
        val u = try { Uri.parse(endereco ?: return null) } catch (_: Exception) { return null }
        val host = u.host?.lowercase() ?: return null
        if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
        val partes = u.pathSegments
        val id = u.getQueryParameter("v")
            ?: if (partes.size >= 2 && partes[0] in listOf("shorts", "embed", "live")) partes[1] else null
        return id?.takeIf { ID.matches(it) }
    }

    /** Pergunta ao YouTube, pelo motor, o título e as resoluções do vídeo; a maior vem primeiro. */
    @Synchronized
    fun opcoes(id: String): Pair<String, List<Opcao>> {
        if (!ligado) {
            NewPipe.init(Rede, Localization("pt", "BR"), ContentCountry("BR"))
            ligado = true
        }
        // De vez em quando o YouTube devolve endereços que recusam a entrega; pedindo de novo vêm endereços bons.
        var erro: Exception = IOException("sem resposta")
        repeat(5) {
            try {
                return consultar(id)
            } catch (e: Recusado) {
                erro = e
            }
        }
        throw erro
    }

    private fun consultar(id: String): Pair<String, List<Opcao>> {
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id")

        // Fica com o som original de melhor qualidade (vídeos dublados trazem várias faixas).
        val sons = info.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == Formato.M4A }
        val som = (sons.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { sons })
            .maxByOrNull { it.averageBitrate }
        val imagens = HashMap<Int, VideoStream>()
        for (f in info.videoOnlyStreams) {
            if (!f.isUrl || f.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP || f.format != Formato.MPEG_4) continue
            if (f.codec?.startsWith("avc1") != true) continue
            val altura = lado(f)
            val tem = imagens[altura]
            if (altura > 0 && (tem == null || f.bitrate > tem.bitrate)) imagens[altura] = f
        }
        val lista = ArrayList<Opcao>()
        if (som != null) {
            val tamanhoSom = tamanho(som.content, som.itagItem?.contentLength ?: -1)
            for (altura in imagens.keys.sortedDescending()) {
                val f = imagens[altura]!!
                lista.add(Opcao("${altura}p", f.content, som.content, f.itagItem?.contentLength ?: -1, tamanhoSom, AGENTE))
            }
        }
        // O arquivo pronto, com imagem e som juntos, só existe em resolução baixa: serve de reserva.
        for (f in info.videoStreams) {
            if (!f.isUrl || f.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP || f.format != Formato.MPEG_4) continue
            val altura = lado(f).takeIf { it > 0 } ?: f.resolution.takeWhile { it.isDigit() }.toIntOrNull() ?: continue
            if (lista.none { it.nome == "${altura}p" }) lista.add(Opcao("${altura}p", f.content, null, f.itagItem?.contentLength ?: -1, 0, AGENTE))
        }
        lista.sortByDescending { it.nome.dropLast(1).toIntOrNull() ?: 0 }
        if (lista.isEmpty()) throw IOException("sem arquivos")
        // Às vezes o YouTube mostra a lista mas recusa a entrega: confere o fim do arquivo antes de oferecer.
        val t = tamanho(lista[0].video, lista[0].tamanhoVideo)
        val prova = URL(lista[0].video + "&range=${maxOf(0, t - 1024)}-${t - 1}").openConnection() as HttpURLConnection
        try {
            prova.connectTimeout = 10000; prova.readTimeout = 10000
            prova.setRequestProperty("User-Agent", AGENTE)
            if (prova.responseCode != 200 && prova.responseCode != 206) throw Recusado(prova.responseCode)
        } finally {
            prova.disconnect()
        }
        return info.name.orEmpty() to lista
    }

    private fun lado(f: VideoStream): Int {
        val l = f.width; val a = f.height
        return if (l > 0 && a > 0) minOf(l, a) else a
    }

    /** O tamanho do arquivo; quando o YouTube não informa na lista, pergunta ao servidor do arquivo. */
    private fun tamanho(endereco: String, informado: Long): Long {
        if (informado > 0) return informado
        val c = URL(endereco).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent", AGENTE)
            c.setRequestProperty("Range", "bytes=0-0")
            if (c.responseCode != 206) throw Recusado(c.responseCode)
            return c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: throw IOException("tamanho desconhecido")
        } finally {
            c.disconnect()
        }
    }

    /** Baixa a opção escolhida para Downloads/YouTube e devolve o nome do arquivo. */
    fun baixar(ctx: Context, opcao: Opcao, titulo: String, parar: () -> Boolean, andamento: (Int) -> Unit): String {
        val pasta = File(ctx.cacheDir, "youtube").apply { deleteRecursively(); mkdirs() }
        try {
            val imagem = File(pasta, "imagem.mp4")
            val som = File(pasta, "som.m4a")
            var pronto: File = imagem
            val tamanhoVideo = tamanho(opcao.video, opcao.tamanhoVideo)
            val total = (tamanhoVideo + opcao.tamanhoAudio).coerceAtLeast(1)
            buscar(opcao.video, opcao.agente, tamanhoVideo, imagem, parar) { andamento((it * 90 / total).toInt().coerceIn(0, 90)) }
            if (opcao.audio != null) {
                val feito = imagem.length()
                buscar(opcao.audio, opcao.agente, opcao.tamanhoAudio, som, parar) { andamento(((feito + it) * 90 / total).toInt().coerceIn(0, 90)) }
                andamento(91)
                pronto = File(pasta, "junto.mp4")
                juntar(imagem, som, pronto, parar) { andamento(91 + it * 7 / 100) }
            }
            conferir(pronto, opcao.audio != null)
            andamento(99)
            val limpo = titulo.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(70).ifEmpty { "YouTube" }
            val nome = "$limpo-${opcao.nome}.mp4"
            val valores = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, nome)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/YouTube")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val r = ctx.contentResolver
            val destino = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores) ?: throw IOException("sem lugar para salvar")
            try {
                r.openOutputStream(destino)!!.use { saida -> pronto.inputStream().use { it.copyTo(saida, 1 shl 16) } }
                r.update(destino, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                r.delete(destino, null, null)
                throw e
            }
            andamento(100)
            return nome
        } finally {
            pasta.deleteRecursively()
        }
    }

    /**
     * O YouTube entrega rápido só quando o arquivo é pedido em pedaços; aqui vários pedaços vêm ao mesmo tempo.
     * Um pedaço que falha é pedido de novo do ponto em que parou, então a queda da conexão não estraga o arquivo.
     */
    private fun buscar(endereco: String, agente: String, tamanho: Long, arquivo: File, parar: () -> Boolean, andamento: (Long) -> Unit) {
        if (tamanho <= 0) throw IOException("tamanho desconhecido")
        RandomAccessFile(arquivo, "rw").use { it.setLength(tamanho) }
        val proximo = AtomicLong(0)
        val feito = AtomicLong(0)
        val erro = AtomicReference<Exception?>(null)
        val linhas = List(CONEXOES) {
            Thread {
                try {
                    RandomAccessFile(arquivo, "rw").use { saida ->
                        val balde = ByteArray(1 shl 16)
                        while (erro.get() == null) {
                            val inicio = proximo.getAndAdd(PEDACO)
                            if (inicio >= tamanho) break
                            val ultimo = minOf(inicio + PEDACO, tamanho) - 1
                            var pos = inicio
                            var falhas = 0
                            while (pos <= ultimo) {
                                if (parar()) throw Cancelado()
                                val c = URL("$endereco&range=$pos-$ultimo").openConnection() as HttpURLConnection
                                try {
                                    c.connectTimeout = 15000; c.readTimeout = 20000
                                    c.setRequestProperty("User-Agent", agente)
                                    val codigo = c.responseCode
                                    if (codigo == 403 || codigo == 404 || codigo == 410) throw Recusado(codigo)
                                    if (codigo != 200 && codigo != 206) throw IOException("resposta $codigo")
                                    c.inputStream.use { entrada ->
                                        while (pos <= ultimo) {
                                            if (parar()) throw Cancelado()
                                            val n = entrada.read(balde, 0, minOf(balde.size.toLong(), ultimo - pos + 1).toInt())
                                            if (n < 0) break
                                            saida.seek(pos); saida.write(balde, 0, n)
                                            pos += n
                                            andamento(feito.addAndGet(n.toLong()))
                                            falhas = 0
                                        }
                                    }
                                } catch (e: Cancelado) {
                                    throw e
                                } catch (e: Recusado) {
                                    throw e
                                } catch (e: IOException) {
                                    // Conexão caiu: espera um pouco e continua do ponto em que parou.
                                    if (++falhas > 12) throw IOException("a internet caiu muitas vezes")
                                    Thread.sleep(minOf(1000L * falhas, 8000L))
                                } finally {
                                    c.disconnect()
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    erro.compareAndSet(null, e)
                }
            }.apply { start() }
        }
        linhas.forEach { it.join() }
        erro.get()?.let { throw it }
        if (feito.get() != tamanho) throw IOException("arquivo incompleto")
    }

    private class Recusado(codigo: Int) : IOException("o YouTube recusou, resposta $codigo")

    /** Antes de entregar, confere que o arquivo abre e tem imagem (e som, quando devia ter). */
    private fun conferir(arquivo: File, comSom: Boolean) {
        val leitor = MediaExtractor()
        try {
            leitor.setDataSource(arquivo.path)
            val tipos = (0 until leitor.trackCount).map { leitor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
            if (tipos.none { it.startsWith("video/") } || (comSom && tipos.none { it.startsWith("audio/") })) throw IOException("arquivo quebrado")
        } finally {
            leitor.release()
        }
    }

    /** Junta a imagem e o som num mp4 só, copiando os dados como estão. */
    private fun juntar(imagem: File, som: File, saida: File, parar: () -> Boolean, andamento: (Int) -> Unit) {
        val leitores = listOf(imagem, som).map { MediaExtractor().apply { setDataSource(it.path) } }
        val junta = MediaMuxer(saida.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            var maior = 4 shl 20
            val faixas = leitores.map { leitor ->
                val n = (0 until leitor.trackCount).first {
                    val tipo = leitor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty()
                    tipo.startsWith("video/") || tipo.startsWith("audio/")
                }
                leitor.selectTrack(n)
                val formato = leitor.getTrackFormat(n)
                if (formato.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) maior = maxOf(maior, formato.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                junta.addTrack(formato)
            }
            junta.start()
            val balde = ByteBuffer.allocate(maior)
            val info = MediaCodec.BufferInfo()
            leitores.forEachIndexed { i, leitor ->
                var conta = 0
                val dura = leitor.getTrackFormat(leitor.sampleTrackIndex).let { if (it.containsKey(MediaFormat.KEY_DURATION)) it.getLong(MediaFormat.KEY_DURATION) else 0L }
                while (true) {
                    val n = leitor.readSampleData(balde, 0)
                    if (n < 0) break
                    if (conta++ % 256 == 0) {
                        if (parar()) throw Cancelado()
                        if (dura > 0) andamento((i * 85 + leitor.sampleTime * (if (i == 0) 85 else 15) / dura).toInt().coerceIn(0, 100))
                    }
                    info.set(0, n, leitor.sampleTime, if (leitor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    junta.writeSampleData(faixas[i], balde, info)
                    leitor.advance()
                }
            }
            junta.stop()
        } finally {
            try { junta.release() } catch (_: Exception) {}
            leitores.forEach { it.release() }
        }
    }
}
