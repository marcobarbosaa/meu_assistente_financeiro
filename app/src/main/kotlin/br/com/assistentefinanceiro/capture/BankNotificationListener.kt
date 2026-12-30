package br.com.assistentefinanceiro.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import br.com.assistentefinanceiro.AssistantApplication
import br.com.assistentefinanceiro.domain.capture.CaptureOutcome
import br.com.assistentefinanceiro.domain.capture.RawNotification
import br.com.assistentefinanceiro.domain.capture.interpret
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Lê as notificações dos bancos autorizados. Nada é registrado em log. */
class BankNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // O que chegou enquanto o serviço estava desligado ainda pode estar na barra.
    override fun onListenerConnected() {
        activeNotifications?.forEach { read(it, replay = true) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = read(sbn, replay = false)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun read(sbn: StatusBarNotification, replay: Boolean) {
        val application = application as AssistantApplication
        // O pacote é filtrado antes de qualquer acesso ao conteúdo.
        val institution = application.capturePackages[sbn.packageName] ?: return
        val settings = CaptureSettings(this)
        if (!settings.isEnabled(institution)) return
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        fun extra(key: String) = notification.extras.getCharSequence(key)?.toString().orEmpty()
        val outcome = interpret(
            RawNotification(
                institution = institution,
                title = extra(Notification.EXTRA_TITLE),
                text = extra(Notification.EXTRA_TEXT),
                bigText = extra(Notification.EXTRA_BIG_TEXT),
                receivedAt = sbn.postTime,
                postedWhen = notification.`when`.takeIf { it > 0 } ?: sbn.postTime,
                key = sbn.key,
            ),
        )
        when (outcome) {
            // Na releitura a mesma notificação não é contada de novo.
            is CaptureOutcome.Discarded -> if (!replay) settings.countDiscard(outcome.reason)
            is CaptureOutcome.Captured -> scope.launch {
                try {
                    if (application.repository.addCapture(outcome.record)) settings.lastCaptureAt = sbn.postTime
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Sem o conteúdo no log; a tela de captura mostra a contagem.
                    settings.failures++
                }
            }
        }
    }
}
