package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.ReceivableKind
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.ReceivableStatus
import br.com.assistentefinanceiro.domain.planning.dateOf
import br.com.assistentefinanceiro.domain.planning.outstanding
import br.com.assistentefinanceiro.domain.planning.paidOf
import br.com.assistentefinanceiro.domain.planning.receiptCandidates
import br.com.assistentefinanceiro.domain.planning.receivedAs
import br.com.assistentefinanceiro.domain.planning.statusOf
import br.com.assistentefinanceiro.domain.planning.validate
import br.com.assistentefinanceiro.domain.planning.valueOf
import java.time.LocalDate

private const val CLOSED_SHOWN = 6

private fun Ledger.describe(receivable: Receivable, today: LocalDate) = listOfNotNull(
    receivable.kind.label,
    receivable.description.takeIf { it.isNotBlank() },
    receivable.due?.let { "prazo ${it.format(FullDay)}" },
    statusOf(receivable, today).label.lowercase(),
).joinToString(", ")

@Composable
fun ReceivablesScreen(ledger: Ledger, navigator: Navigator) {
    val today = LocalDate.now()
    val (open, closed) = ledger.receivables.partition { ledger.outstanding(it) > Money(0) }
    Screen(
        title = "Valores a receber",
        onBack = navigator.back,
        action = { PrimaryButton("Adicionar", { navigator.open("editreceivable/0") }) },
    ) {
        if (ledger.receivables.isEmpty()) {
            Muted("Ninguém anotado. Use para empréstimo, reembolso ou compra dividida.")
        }
        if (open.isNotEmpty()) {
            AmountLine("Total a receber", open.fold(Money(0)) { sum, it -> sum + ledger.outstanding(it) }, emphasis = true)
        }
        open.sortedWith(compareBy<Receivable, LocalDate?>(nullsLast()) { it.due }.thenBy { it.id }).forEach {
            ListRow(
                title = it.person,
                subtitle = ledger.describe(it, today),
                value = ledger.outstanding(it).format(),
                onClick = { navigator.open("receivable/${it.id}") },
            )
        }
        if (closed.isNotEmpty()) {
            Section("Encerrados")
            closed.sortedByDescending { it.since }.take(CLOSED_SHOWN).forEach {
                ListRow(
                    title = it.person,
                    subtitle = ledger.describe(it, today),
                    value = it.amount.format(),
                    onClick = { navigator.open("receivable/${it.id}") },
                )
            }
        }
    }
}

@Composable
fun ReceivableScreen(id: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val today = LocalDate.now()
    val receivable = ledger.receivables.firstOrNull { it.id == id }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    Screen(title = receivable?.person ?: "A receber", onBack = navigator.back) {
        if (receivable == null) {
            Muted("Este registro não existe mais.")
            return@Screen
        }
        val left = ledger.outstanding(receivable)
        Muted(ledger.describe(receivable, today))
        AmountLine("Valor", receivable.amount)
        AmountLine("Recebido", ledger.paidOf(receivable))
        AmountLine("Falta", left, emphasis = true)

        if (left > Money(0)) {
            PrimaryButton(
                "Registrar recebimento",
                { navigator.open("receive/$id") },
                Modifier.padding(top = 16.dp),
            )
            val asRefund = receivable.kind.receivedAs == TransactionType.REFUND
            Muted(
                if (asRefund) {
                    "Entra como estorno: devolve o que saiu e não conta como receita."
                } else {
                    "Entra como receita."
                },
            )
            val candidates = ledger.receiptCandidates(receivable)
            if (candidates.isNotEmpty()) {
                Section("Já está registrado?")
                if (asRefund && candidates.any { it.type == TransactionType.INCOME }) {
                    Muted("Uma receita escolhida aqui passa a ser estorno.")
                }
                candidates.forEach {
                    ListRow(
                        title = "É este: ${it.description.ifBlank { it.type.label }}",
                        subtitle = it.date.format(FullDay),
                        value = it.amount.format(),
                        onClick = { viewModel.run { markReceived(id, it.id, today) } },
                    )
                }
            }
            SecondaryButton("Já recebi, sem lançamento", { confirming = true }, Modifier.padding(top = 16.dp))
        }

        val payments = ledger.receivablePayments.filter { it.receivableId == id }
            .sortedByDescending { ledger.dateOf(it) }
        if (payments.isNotEmpty()) {
            Section("Recebimentos")
            payments.forEach {
                ListRow(
                    title = ledger.dateOf(it).format(FullDay),
                    subtitle = if (it.transactionId == null) "Sem lançamento" else "Com lançamento",
                    value = ledger.valueOf(it).format(),
                    onClick = { removing = it.id },
                )
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Editar", { navigator.open("editreceivable/$id") })
            SecondaryButton("Excluir", { deleting = true })
        }
        val status = ledger.statusOf(receivable, today)
        if (status != ReceivableStatus.RECEIVED) {
            val off = receivable.writtenOff
            SecondaryButton(
                if (off) "Voltar a cobrar" else "Desistir de receber",
                { viewModel.run { save(receivable.copy(writtenOff = !off)) } },
                Modifier.padding(top = 8.dp),
            )
        }
    }

    if (confirming) {
        ConfirmDialog(
            title = "Dar como recebido?",
            text = "Nada é lançado. Use quando o saldo da conta já reflete este valor.",
            confirm = "Confirmar",
            onConfirm = {
                confirming = false
                viewModel.run { markReceived(id, null, today) }
            },
            onDismiss = { confirming = false },
        )
    }
    removing?.let { paymentId ->
        ConfirmDialog(
            title = "Desfazer este recebimento?",
            text = "O valor volta a ficar em aberto. O lançamento, se houver, continua.",
            confirm = "Desfazer",
            onConfirm = {
                removing = null
                viewModel.run { removePayment(paymentId) }
            },
            onDismiss = { removing = null },
        )
    }
    if (deleting) {
        ConfirmDialog(
            title = "Excluir registro?",
            text = "Os lançamentos continuam.",
            confirm = "Excluir",
            onConfirm = {
                deleting = false
                viewModel.submit { deleteReceivable(id) }
            },
            onDismiss = { deleting = false },
        )
    }
}

/** [fromTransaction] é a compra dividida com alguém, quando o registro nasce de um lançamento. */
@Composable
fun ReceivableFormScreen(
    id: Long,
    ledger: Ledger,
    viewModel: MainViewModel,
    navigator: Navigator,
    fromTransaction: Long? = null,
) {
    val original = remember(id) { ledger.receivables.firstOrNull { it.id == id } }
    val purchase = remember(fromTransaction) { ledger.transactions.firstOrNull { it.id == fromTransaction } }
    var kind by rememberSaveable {
        mutableStateOf(original?.kind ?: if (purchase != null) ReceivableKind.SPLIT else ReceivableKind.LOAN)
    }
    var person by rememberSaveable { mutableStateOf(original?.person ?: "") }
    var description by rememberSaveable { mutableStateOf(original?.description ?: purchase?.description ?: "") }
    var amount by rememberSaveable { mutableStateOf(original?.amount?.editable() ?: "") }
    var since by rememberSaveable { mutableStateOf((original?.since ?: purchase?.date ?: LocalDate.now()).toString()) }
    var dated by rememberSaveable { mutableStateOf(original?.due != null) }
    var due by rememberSaveable { mutableStateOf((original?.due ?: LocalDate.now().plusDays(30)).toString()) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }

    val draft = Receivable(
        id = id,
        kind = kind,
        person = person.trim(),
        description = description.trim(),
        amount = Money.parseBrl(amount) ?: Money(0),
        since = LocalDate.parse(since),
        due = LocalDate.parse(due).takeIf { dated },
        transactionId = original?.transactionId ?: purchase?.id,
        writtenOff = original?.writtenOff ?: false,
    )
    val errors = draft.validate()

    Screen(title = if (id == 0L) "Novo valor a receber" else "Editar", onBack = navigator.back) {
        SelectField("Tipo", ReceivableKind.entries.map { it to it.label }, kind) { kind = it }
        Field("Quem deve", person, { person = it })
        Field("Do que se trata (opcional)", description, { description = it })
        Field("Valor que devem (R$)", amount, { amount = it }, keyboard = KeyboardType.Decimal)
        PickerField("Desde", LocalDate.parse(since).format(FullDay)) { picking = "since" }
        SwitchRow("Tem prazo", "Aparece no calendário.", dated) { dated = it }
        if (dated) PickerField("Prazo", LocalDate.parse(due).format(FullDay)) { picking = "due" }
        if (attempted) errors.forEach { Failure(it.message) }
        PrimaryButton(
            "Salvar",
            enabled = !viewModel.busy,
            modifier = Modifier.padding(top = 20.dp),
            onClick = {
                attempted = true
                if (errors.isEmpty()) viewModel.submit { save(draft) }
            },
        )
    }

    picking?.let { which ->
        DayPicker(
            LocalDate.parse(if (which == "since") since else due),
            onPick = { if (which == "since") since = it.toString() else due = it.toString() },
            onDismiss = { picking = null },
        )
    }
}
