package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.ledger.alreadyCaptured
import br.com.assistentefinanceiro.domain.ledger.asTransfer
import br.com.assistentefinanceiro.domain.ledger.counterpartFor
import br.com.assistentefinanceiro.domain.ledger.matchesFor
import br.com.assistentefinanceiro.domain.ledger.transferPartner
import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.Ledger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val ShortMoment = DateTimeFormatter.ofPattern("dd/MM HH:mm")
private val ShortDay = DateTimeFormatter.ofPattern("dd/MM")

fun momentLabel(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(ShortMoment)

@Composable
fun ReviewScreen(ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    var ignoring by rememberSaveable { mutableStateOf<Long?>(null) }
    val pending = ledger.captures.filter { it.pending }.sortedByDescending { it.receivedAt }

    Screen(title = "Para revisar", onBack = navigator.back) {
        if (pending.isEmpty()) Muted("Nada para revisar.")
        pending.forEach { record ->
            PendingCapture(record, ledger, viewModel, navigator, onIgnore = { ignoring = record.id })
        }
    }

    ignoring?.let { id ->
        ConfirmDialog(
            title = "Ignorar esta captura?",
            text = "Ela sai da fila e nenhum lançamento é criado.",
            confirm = "Ignorar",
            onConfirm = {
                ignoring = null
                viewModel.run { ignoreCapture(id) }
            },
            onDismiss = { ignoring = null },
        )
    }
}

@Composable
private fun PendingCapture(
    record: CaptureRecord,
    ledger: Ledger,
    viewModel: MainViewModel,
    navigator: Navigator,
    onIgnore: () -> Unit,
) {
    // A única superfície própria do app: é o que pede uma ação.
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            Text(
                "${Institution.labelOf(record.institutionId)}, ${momentLabel(record.receivedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            Text(record.amount.format(), style = MaterialTheme.typography.titleLarge)
            Text(record.text, style = MaterialTheme.typography.bodyLarge)
            Text(
                record.suggestedType?.let { "Parece: ${it.label.lowercase()}" } ?: "Tipo não identificado",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )

            // Junta com a outra ponta, esteja ela na fila ou já registrada como receita ou despesa.
            val counterpart = ledger.counterpartFor(record)?.takeIf { ledger.asTransfer(it, record) != null }
            val transferRoute = when {
                ledger.transferPartner(record) != null -> "transfer/${record.id}"
                counterpart != null -> "merge/${record.id}"
                else -> null
            }
            if (transferRoute != null) {
                SecondaryButton(
                    "É uma transferência entre suas contas",
                    { navigator.open(transferRoute) },
                    Modifier.fillMaxWidth(),
                )
            }
            val matches = ledger.matchesFor(record).take(3)
            if (matches.isNotEmpty()) {
                Text("Já está registrado?", style = MaterialTheme.typography.titleSmall)
                matches.forEach { item ->
                    SecondaryButton(
                        "É este: ${item.description.ifBlank { item.type.label }}, ${item.date.format(ShortDay)}" +
                            if (ledger.alreadyCaptured(item, record)) " (já tem notificação)" else "",
                        { viewModel.run { linkCapture(record.id, item.id) } },
                        Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Registrar", { navigator.open("confirm/${record.id}") })
                TextButton(onClick = onIgnore) { Text("Ignorar") }
            }
        }
    }
}
