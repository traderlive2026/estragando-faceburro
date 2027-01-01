package br.com.estragando.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Baixa o vídeo do YouTube em segundo plano: continua com a tela apagada ou com o app fechado,
 * e mostra o andamento nas notificações.
 */
class Baixador : Service() {

    companion object {
        @Volatile var ativo = false
        @Volatile var andamento = 0
        /** Resultado do último download, para o app mostrar uma vez. */
        @Volatile var fim: String? = null
        val parar = AtomicBoolean(false)
        private var opcao: Youtube.Opcao? = null
        private var titulo = ""
        private const val CANAL = "downloads"

        fun comecar(ctx: Context, o: Youtube.Opcao, t: String) {
            if (ativo) return
            opcao = o; titulo = t; andamento = 0; fim = null; parar.set(false); ativo = true
            ctx.startForegroundService(Intent(ctx, Baixador::class.java))
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val o = opcao
        val avisos = getSystemService(NotificationManager::class.java)
        avisos.createNotificationChannel(NotificationChannel(CANAL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, nota(0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, nota(0, true))
        if (o == null) { ativo = false; stopSelf(); return START_NOT_STICKY }
        opcao = null
        val acordado = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ef:baixar").apply { acquire(60 * 60 * 1000L) }
        Thread {
            var ultimo = -1
            val resultado = try {
                val nome = Youtube.baixar(applicationContext, o, titulo, { parar.get() }) { n ->
                    andamento = n
                    if (n != ultimo) { ultimo = n; avisos.notify(7, nota(n, true)) }
                }
                "Pronto: o vídeo está em Downloads, pasta YouTube.\n$nome"
            } catch (_: Youtube.Cancelado) {
                "Download cancelado."
            } catch (e: Exception) {
                Log.w("EF", "youtube baixar: $e")
                "Não foi possível baixar este vídeo do YouTube (${e.message ?: "falha"})."
            }
            try { acordado.release() } catch (_: Exception) {}
            fim = resultado
            ativo = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            avisos.notify(8, nota(-1, false, resultado))
            stopSelf()
        }.start()
        return START_NOT_STICKY
    }

    private fun nota(n: Int, fixa: Boolean, texto: String? = null): Notification {
        val abrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(if (fixa) "Baixando do YouTube" else "YouTube")
            .setContentText(texto ?: if (n >= 90) "Juntando imagem e som…" else "$n%")
            .setContentIntent(abrir)
            .setOngoing(fixa)
            .setOnlyAlertOnce(true)
        if (fixa) b.setSmallIcon(android.R.drawable.stat_sys_download).setProgress(100, n, false)
        if (texto != null) b.setStyle(Notification.BigTextStyle().bigText(texto)).setAutoCancel(true)
        return b.build()
    }
}
