package br.com.assistentefinanceiro.ui

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.capture.BankNotificationListener
import br.com.assistentefinanceiro.capture.CaptureSettings
import br.com.assistentefinanceiro.domain.capture.BankPackages
import br.com.assistentefinanceiro.domain.capture.DiscardReason
import br.com.assistentefinanceiro.domain.capture.sampleText
import br.com.assistentefinanceiro.domain.model.Ledger

private fun Context.listener() = ComponentName(this, BankNotificationListener::class.java)

private fun Context.hasListenerAccess() =
    getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listener())

private fun Context.openListenerSettings() {
    val general = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    val detail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener().flattenToString())
    } else {
        general
    }
    try {
        startActivity(detail)
    } catch (error: ActivityNotFoundException) {
        startActivity(general)
    }
}

@Composable
fun CaptureScreen(ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val context = LocalContext.current
    val settings = remember { CaptureSettings(context) }
    var granted by remember { mutableStateOf(context.hasListenerAccess()) }
    // O usuário muda o acesso fora do app; confere de novo na volta.
    LifecycleResumeEffect(Unit) {
        granted = context.hasListenerAccess()
        onPauseOrDispose {}
    }
    var samples by rememberSaveable { mutableStateOf<String?>(null) }
    var changed by remember { mutableStateOf(0) }

    Screen(title = "Captura de notificações", onBack = navigator.back) {
        Muted(
            "Lê só as notificações do Inter, Nubank e PicPay. Não é sincronização bancária: " +
                "o que o celular não mostrar não chega aqui.",
        )
        Section(if (granted) "Acesso concedido" else "Acesso não concedido")
        SecondaryButton("Abrir ajustes do Android", { context.openListenerSettings() })
        if (!granted) {
            Muted(
                "Se o Android não deixar ligar, abra as informações do app no aparelho e, no menu " +
                    "de três pontos, escolha “Permitir configurações restritas”.",
            )
        }

        Section("Instituições")
        BankPackages.values.forEach { institution ->
            val enabled = remember(changed) { settings.isEnabled(institution) }
            SwitchRow(
                title = institution.label,
                subtitle = when {
                    !enabled -> "Desligada"
                    granted -> "Capturando"
                    else -> "Aguardando acesso"
                },
                checked = enabled,
            ) {
                settings.setEnabled(institution, it)
                changed++
            }
        }

        Section("Situação")
        val last = settings.lastCaptureAt
        Muted(if (last == 0L) "Nenhuma captura ainda." else "Última captura: ${momentLabel(last)}")
        val discarded = DiscardReason.entries.map { it to settings.discarded(it) }.filter { it.second > 0 }
        if (discarded.isNotEmpty()) {
            Muted("Descartadas sem gravar: " + discarded.joinToString { "${it.first.label.lowercase()} (${it.second})" })
        }
        if (settings.failures > 0) Muted("Falhas ao gravar: ${settings.failures}")
        val pending = ledger.captures.count { it.pending }
        ListRow("Para revisar", value = pending.toString(), onClick = { navigator.open("review") })

        if (ledger.captures.isNotEmpty()) {
            SecondaryButton(
                "Exportar amostras",
                { samples = sampleText(ledger.captures) },
                Modifier.padding(top = 16.dp),
            )
        }
    }

    samples?.let { text ->
        AlertDialog(
            onDismissRequest = { samples = null },
            title = { Text("Amostras") },
            text = {
                Column {
                    Text("Os números viraram 9. Apague nomes e o que mais for pessoal antes de salvar.")
                    OutlinedTextField(
                        value = text,
                        onValueChange = { samples = it },
                        modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    samples = null
                    viewModel.exportText(text, "amostras-notificacoes.txt")
                }) { Text("Salvar arquivo") }
            },
            dismissButton = { TextButton(onClick = { samples = null }) { Text("Cancelar") } },
        )
    }
}
