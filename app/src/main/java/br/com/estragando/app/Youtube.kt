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
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

/**
 * Baixa vídeos do YouTube.
 *
 * A página do YouTube não mostra o endereço dos arquivos, então o app pergunta ao próprio YouTube,
 * sem conta e sem cookies, quais arquivos existem para o vídeo. Nas resoluções altas a imagem e o som
 * vêm em arquivos separados; o app baixa os dois e junta num mp4, sem converter nada.
 */
object Youtube {

    class Opcao(val nome: String, val video: String, val audio: String?, val tamanhoVideo: Long, val tamanhoAudio: Long, val agente: String) {
        val tamanho get() = tamanhoVideo + tamanhoAudio
    }

    class Cancelado : IOException("cancelado")

    /** Um jeito de se apresentar ao YouTube. Quando um é recusado para um vídeo, o app tenta o seguinte. */
    private class Caminho(val numero: String, val versao: String, val agente: String, val cliente: JSONObject)

    private val CAMINHOS get() = listOf(
        Caminho("28", "1.62.27", "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            JSONObject().put("clientName", "ANDROID_VR").put("deviceMake", "Oculus").put("deviceModel", "Quest 3")
                .put("androidSdkVersion", 32).put("osName", "Android").put("osVersion", "12L")),
        Caminho("3", "20.10.38", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip",
            JSONObject().put("clientName", "ANDROID").put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")),
        Caminho("5", "20.10.4", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            JSONObject().put("clientName", "IOS").put("deviceMake", "Apple").put("deviceModel", "iPhone16,2")
                .put("osName", "iPhone").put("osVersion", "18.3.2.22D82")),
    )
    private const val PEDACO = 8L * 1024 * 1024
    private val ID = Regex("[A-Za-z0-9_-]{11}")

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

    /** Pergunta ao YouTube o título e as resoluções do vídeo; a maior vem primeiro. */
    fun opcoes(id: String): Pair<String, List<Opcao>> {
        var erro: Exception = IOException("sem resposta")
        for (caminho in CAMINHOS) {
            try {
                return opcoes(id, caminho)
            } catch (e: Exception) {
                erro = e
            }
        }
        throw erro
    }

    private fun opcoes(id: String, caminho: Caminho): Pair<String, List<Opcao>> {
        val pedido = JSONObject()
            .put("videoId", id).put("contentCheckOk", true).put("racyCheckOk", true)
            .put("context", JSONObject().put("client", caminho.cliente.put("clientVersion", caminho.versao).put("hl", "pt").put("gl", "BR")))
        val c = URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection
        val texto = try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 15000; c.readTimeout = 20000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", caminho.agente)
            c.setRequestProperty("X-YouTube-Client-Name", caminho.numero)
            c.setRequestProperty("X-YouTube-Client-Version", caminho.versao)
            c.outputStream.use { it.write(pedido.toString().toByteArray()) }
            if (c.responseCode != 200) throw IOException("resposta ${c.responseCode}")
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
        val j = JSONObject(texto)
        if (j.optJSONObject("playabilityStatus")?.optString("status") != "OK") throw IOException("vídeo não liberado")
        val titulo = j.optJSONObject("videoDetails")?.optString("title").orEmpty()
        val dados = j.optJSONObject("streamingData") ?: throw IOException("sem arquivos")

        var som: JSONObject? = null
        val imagens = HashMap<Int, JSONObject>()
        val separados = dados.optJSONArray("adaptiveFormats")
        for (i in 0 until (separados?.length() ?: 0)) {
            val f = separados!!.getJSONObject(i)
            val tipo = f.optString("mimeType")
            if (!f.has("url")) continue
            if (tipo.startsWith("audio/mp4")) {
                // Fica com o som original de melhor qualidade (vídeos dublados trazem várias faixas).
                val original = f.optJSONObject("audioTrack")?.optBoolean("audioIsDefault", true) ?: true
                if (original && (som == null || f.optInt("bitrate") > som.optInt("bitrate"))) som = f
            } else if (tipo.startsWith("video/mp4") && tipo.contains("avc1")) {
                val altura = lado(f)
                val tem = imagens[altura]
                if (altura > 0 && (tem == null || f.optInt("bitrate") > tem.optInt("bitrate"))) imagens[altura] = f
            }
        }
        val lista = ArrayList<Opcao>()
        if (som != null) {
            for (altura in imagens.keys.sortedDescending()) {
                val f = imagens[altura]!!
                lista.add(Opcao("${altura}p", f.getString("url"), som.getString("url"), f.optLong("contentLength"), som.optLong("contentLength"), caminho.agente))
            }
        }
        // O arquivo pronto, com imagem e som juntos, só existe em resolução baixa: serve de reserva.
        val juntos = dados.optJSONArray("formats")
        for (i in 0 until (juntos?.length() ?: 0)) {
            val f = juntos!!.getJSONObject(i)
            val altura = lado(f)
            if (f.has("url") && f.optString("mimeType").startsWith("video/mp4") && lista.none { it.nome == "${altura}p" }) {
                lista.add(Opcao("${altura}p", f.getString("url"), null, f.optLong("contentLength"), 0, caminho.agente))
            }
        }
        lista.sortByDescending { it.nome.dropLast(1).toIntOrNull() ?: 0 }
        if (lista.isEmpty()) throw IOException("sem arquivos")
        // Às vezes o YouTube mostra a lista mas recusa a entrega: confere antes de oferecer.
        val prova = URL(lista[0].video + "&range=0-1023").openConnection() as HttpURLConnection
        try {
            prova.connectTimeout = 10000; prova.readTimeout = 10000
            prova.setRequestProperty("User-Agent", caminho.agente)
            if (prova.responseCode != 200 && prova.responseCode != 206) throw IOException("entrega recusada ${prova.responseCode}")
        } finally {
            prova.disconnect()
        }
        return titulo to lista
    }

    private fun lado(f: JSONObject): Int {
        val l = f.optInt("width"); val a = f.optInt("height")
        return if (l > 0 && a > 0) minOf(l, a) else a
    }

    /** Baixa a opção escolhida para Downloads/YouTube e devolve o nome do arquivo. */
    fun baixar(ctx: Context, opcao: Opcao, titulo: String, parar: () -> Boolean, andamento: (Int) -> Unit): String {
        val pasta = File(ctx.cacheDir, "youtube").apply { deleteRecursively(); mkdirs() }
        try {
            val imagem = File(pasta, "imagem.mp4")
            val som = File(pasta, "som.m4a")
            var pronto: File = imagem
            val total = opcao.tamanho.coerceAtLeast(1)
            buscar(opcao.video, opcao.agente, imagem, parar) { andamento((it * 96 / total).toInt().coerceIn(0, 96)) }
            if (opcao.audio != null) {
                val feito = imagem.length()
                buscar(opcao.audio, opcao.agente, som, parar) { andamento(((feito + it) * 96 / total).toInt().coerceIn(0, 96)) }
                andamento(97)
                pronto = File(pasta, "junto.mp4")
                juntar(imagem, som, pronto, parar)
            }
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

    /** O YouTube entrega rápido só quando o arquivo é pedido em pedaços. */
    private fun buscar(endereco: String, agente: String, arquivo: File, parar: () -> Boolean, andamento: (Long) -> Unit) {
        val balde = ByteArray(1 shl 16)
        var feito = 0L
        var falhas = 0
        arquivo.outputStream().use { saida ->
            while (true) {
                if (parar()) throw Cancelado()
                val c = URL("$endereco&range=$feito-${feito + PEDACO - 1}").openConnection() as HttpURLConnection
                var veio = 0L
                try {
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    c.setRequestProperty("User-Agent", agente)
                    val codigo = c.responseCode
                    if (codigo != 200 && codigo != 206) throw IOException("resposta $codigo")
                    c.inputStream.use { entrada ->
                        while (true) {
                            if (parar()) throw Cancelado()
                            val n = entrada.read(balde)
                            if (n < 0) break
                            saida.write(balde, 0, n)
                            veio += n
                            andamento(feito + veio)
                        }
                    }
                    falhas = 0
                } catch (e: Cancelado) {
                    throw e
                } catch (e: IOException) {
                    // Falha no meio do pedaço: o que chegou fica, e o próximo pedido continua dali.
                    if (++falhas > 4) throw e
                    Thread.sleep(1500)
                } finally {
                    c.disconnect()
                }
                feito += veio
                if (falhas == 0 && veio < PEDACO) break
            }
        }
        if (feito == 0L) throw IOException("arquivo vazio")
    }

    /** Junta a imagem e o som num mp4 só, copiando os dados como estão. */
    private fun juntar(imagem: File, som: File, saida: File, parar: () -> Boolean) {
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
                while (true) {
                    val n = leitor.readSampleData(balde, 0)
                    if (n < 0) break
                    if (conta++ % 256 == 0 && parar()) throw Cancelado()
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
