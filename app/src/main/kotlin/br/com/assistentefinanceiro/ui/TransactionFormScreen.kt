package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.ledger.MAX_INSTALLMENTS
import br.com.assistentefinanceiro.domain.ledger.invoiceMonthOf
import br.com.assistentefinanceiro.domain.ledger.invoicesOf
import br.com.assistentefinanceiro.domain.ledger.lastClosedAt
import br.com.assistentefinanceiro.domain.ledger.suggestedInvoice
import br.com.assistentefinanceiro.domain.planning.Occurrence
import br.com.assistentefinanceiro.domain.ledger.validate
import br.com.assistentefinanceiro.domain.model.HistoryEntry
import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val Day = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val Moment = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

private const val NONE = -1L

private fun accountKey(id: Long) = "a:$id"

private fun cardKey(id: Long) = "c:$id"

private fun String.idOf(kind: String): Long? = if (startsWith("$kind:")) substringAfter(':').toLong() else null

// Cada parte da divisão vira "categoria|valor" para sobreviver à recriação da tela.
private fun part(category: Long, amount: String) = "$category|$amount"

private fun String.partCategory() = substringBefore('|').toLong()

private fun String.partAmount() = substringAfter('|')

@Composable
fun TransactionFormScreen(
    id: Long,
    ledger: Ledger,
    viewModel: MainViewModel,
    navigator: Navigator,
    /** Capturas que este lançamento confirma, e o que elas permitem preencher. */
    captureIds: List<Long> = emptyList(),
    suggestion: Transaction? = null,
    /** Vencimento que este lançamento paga. */
    settles: Occurrence? = null,
    /** Dívida de alguém que este lançamento abate. */
    receives: Receivable? = null,
) {
    val original = remember(id) { ledger.transactions.firstOrNull { it.id == id } }
    // A sugestão vale mais que o gravado: é como um lançamento vira transferência.
    val initial = suggestion ?: original
    val captures = ledger.captures.filter { it.id in captureIds }
    // Numa captura, o que não é certo fica para o usuário escolher.
    val initialSource = if (initial != null) {
        initial.accountId?.let(::accountKey) ?: initial.cardId?.let(::cardKey) ?: ""
    } else {
        ledger.accounts.firstOrNull()?.let { accountKey(it.id) }
            ?: ledger.cards.firstOrNull()?.let { cardKey(it.id) }
            ?: ""
    }
    val initialDestination = when (initial?.type) {
        TransactionType.TRANSFER -> initial.toAccountId?.let(::accountKey)
        TransactionType.CARD_PAYMENT -> initial.cardId?.let(::cardKey)
        else -> null
    } ?: ""

    var type by rememberSaveable { mutableStateOf(initial?.type ?: TransactionType.EXPENSE) }
    // Sem tipo reconhecido na notificação, nada é presumido.
    var typeChosen by rememberSaveable { mutableStateOf(captures.none { it.suggestedType == null }) }
    var amount by rememberSaveable { mutableStateOf(initial?.amount?.takeIf { it > Money(0) }?.editable() ?: "") }
    var installments by rememberSaveable { mutableStateOf(initial?.installments?.takeIf { it > 1 }?.toString() ?: "") }
    var invoiceChoice by rememberSaveable { mutableStateOf("") }
    var alreadyPaid by rememberSaveable { mutableStateOf(initial?.paidInstallments?.takeIf { it > 0 }?.toString() ?: "") }
    var date by rememberSaveable { mutableStateOf((initial?.date ?: LocalDate.now()).toString()) }
    var description by rememberSaveable { mutableStateOf(initial?.description ?: "") }
    var source by rememberSaveable { mutableStateOf(initialSource) }
    var destination by rememberSaveable { mutableStateOf(initialDestination) }
    var category by rememberSaveable { mutableStateOf(initial?.categoryId ?: NONE) }
    var splitting by rememberSaveable { mutableStateOf(initial?.splits?.isNotEmpty() == true) }
    var parts by rememberSaveable {
        mutableStateOf(
            initial?.splits?.map { part(it.categoryId ?: NONE, it.amount.editable()) }
                ?.let { ArrayList(it) }
                ?.takeIf { it.isNotEmpty() }
                ?: arrayListOf(part(NONE, ""), part(NONE, "")),
        )
    }
    var notes by rememberSaveable { mutableStateOf(initial?.notes ?: "") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    var history by remember { mutableStateOf(emptyList<HistoryEntry>()) }

    LaunchedEffect(id) {
        if (id != 0L) viewModel.run { history = history(id) }
    }

    val accounts = ledger.accounts.map { accountKey(it.id) to it.name }
    val cards = ledger.cards.map { cardKey(it.id) to "Cartão ${it.name}" }
    val spends = type == TransactionType.EXPENSE || type == TransactionType.REFUND
    val sources = if (spends) accounts + cards else accounts
    val destinations = when (type) {
        TransactionType.TRANSFER -> accounts
        TransactionType.CARD_PAYMENT -> cards
        else -> emptyList()
    }
    val categorized = destinations.isEmpty() && type != TransactionType.TRANSFER &&
        type != TransactionType.CARD_PAYMENT
    // Uma escolha que deixou de valer ao trocar o tipo não é enviada escondida.
    val from = source.takeIf { key -> sources.any { it.first == key } }.orEmpty()
    val to = destination.takeIf { key -> destinations.any { it.first == key } }.orEmpty()
    val value = Money.parseBrl(amount)
    val cardPurchase = type == TransactionType.EXPENSE && from.idOf("c") != null
    val count = if (installments.isBlank()) 1 else installments.toIntOrNull() ?: 0
    val paid = if (alreadyPaid.isBlank()) 0 else alreadyPaid.toIntOrNull() ?: -1
    val paidCard = ledger.cards.firstOrNull { it.id == to.idOf("c") }.takeIf { type == TransactionType.CARD_PAYMENT }
    val invoiceMonth = paidCard?.let { card ->
        val day = LocalDate.parse(date)
        invoiceChoice.takeIf { it.isNotEmpty() }?.let(YearMonth::parse)
            ?: initial?.invoice
            // Pagamento gravado sem fatura continua valendo o que valia.
            ?: original?.let { card.lastClosedAt(it.date) }
            ?: ledger.suggestedInvoice(card, day)
    }

    val draft = Transaction(
        id = id,
        type = type,
        amount = value ?: Money(0),
        date = LocalDate.parse(date),
        description = description.trim(),
        accountId = from.idOf("a"),
        cardId = from.idOf("c") ?: to.idOf("c"),
        toAccountId = to.idOf("a"),
        categoryId = category.takeIf { categorized && !splitting && it != NONE },
        splits = if (categorized && splitting) {
            parts.map { Split(it.partCategory().takeIf { c -> c != NONE }, Money.parseBrl(it.partAmount()) ?: Money(0)) }
        } else {
            emptyList()
        },
        notes = notes.trim(),
        origin = initial?.origin ?: Origin.MANUAL,
        installments = if (cardPurchase) count else 1,
        paidInstallments = if (cardPurchase && count > 1) paid else 0,
        invoice = invoiceMonth,
    )
    val errors = ledger.validate(draft)

    val title = when {
        captureIds.isNotEmpty() -> "Confirmar captura"
        id == 0L -> "Novo lançamento"
        else -> "Lançamento"
    }
    Screen(title = title, onBack = navigator.back) {
        captures.forEach {
            Muted("${it.text}\n${Institution.labelOf(it.institutionId)}, ${momentLabel(it.receivedAt)}")
        }
        if (ledger.accounts.isEmpty() && ledger.cards.isEmpty()) {
            Muted("Cadastre uma conta ou um cartão antes de registrar.")
            PrimaryButton("Adicionar conta", { navigator.open("account/0") }, Modifier.padding(top = 16.dp))
            return@Screen
        }
        val types = TransactionType.entries.map { it to it.label }
        SelectField("Tipo", types, type.takeIf { typeChosen }) {
            type = it
            typeChosen = true
        }
        Field("Valor (R$)", amount, { amount = it }, keyboard = KeyboardType.Decimal)
        PickerField("Data", LocalDate.parse(date).format(Day)) { pickingDate = true }
        Field("Descrição", description, { description = it })
        val comesIn = type == TransactionType.INCOME || type == TransactionType.REFUND
        SelectField(if (comesIn) "Entrou em" else "Saiu de", sources, from) { source = it }
        if (destinations.isNotEmpty()) {
            SelectField("Para", destinations, to) { destination = it }
        }
        if (paidCard != null && invoiceMonth != null) {
            val day = LocalDate.parse(date)
            val pending = ledger.invoicesOf(paidCard.id, day).filter { it.remaining > Money(0) }.map { it.month }
            val months = pending + paidCard.lastClosedAt(day) + paidCard.invoiceMonthOf(day) + invoiceMonth
            SelectField("Paga até a fatura de", months.distinct().sorted().map { it to invoiceName(it) }, invoiceMonth) {
                invoiceChoice = it.toString()
            }
            if (invoiceMonth !in pending) Muted("Sem compras em aberto nesta fatura: confira o valor no banco.")
        }
        if (cardPurchase) {
            Field("Parcelas", installments, { installments = it }, keyboard = KeyboardType.Number)
            if (count > 1) {
                Field("Pagas antes de registrar aqui", alreadyPaid, { alreadyPaid = it }, keyboard = KeyboardType.Number)
                Muted("Não conte parcelas pagas por um pagamento de fatura já lançado no app.")
                if (value != null && value > Money(0) && count <= MAX_INSTALLMENTS) {
                    Muted("$count parcelas de ${value.split(count).last().format()}")
                }
            }
        }

        if (categorized) {
            val categories = listOf(NONE to "Sem categoria") + ledger.categories.map { it.id to it.name }
            if (!splitting) SelectField("Categoria", categories, category) { category = it }
            TextButton(onClick = { splitting = !splitting }) {
                Text(if (splitting) "Usar uma categoria só" else "Dividir entre categorias")
            }
            if (splitting) {
                parts.forEachIndexed { index, item ->
                    fun replace(updated: String) {
                        parts = ArrayList(parts).also { it[index] = updated }
                    }
                    SelectField("Categoria da parte ${index + 1}", categories, item.partCategory()) {
                        replace(part(it, item.partAmount()))
                    }
                    Field(
                        "Valor da parte ${index + 1}",
                        item.partAmount(),
                        { replace(part(item.partCategory(), it)) },
                        keyboard = KeyboardType.Decimal,
                    )
                    if (parts.size > 2) {
                        TextButton(onClick = { parts = ArrayList(parts).also { it.removeAt(index) } }) {
                            Text("Remover parte ${index + 1}")
                        }
                    }
                }
                TextButton(onClick = { parts = ArrayList(parts + part(NONE, "")) }) { Text("Adicionar parte") }
                if (value != null) {
                    val typed = parts.fold(Money(0)) { sum, it -> sum + (Money.parseBrl(it.partAmount()) ?: Money(0)) }
                    Muted("Falta dividir ${(value - typed).format()}")
                }
            }
        }
        Field("Observações", notes, { notes = it })

        if (attempted) {
            val messages = listOfNotNull("Escolha o tipo.".takeIf { !typeChosen }) + errors.map { it.message }
            messages.forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
            PrimaryButton(
                "Salvar",
                enabled = !viewModel.busy,
                onClick = {
                    attempted = true
                    if (typeChosen && errors.isEmpty()) {
                        viewModel.submit {
                            when {
                                settles != null -> pay(settles.commitment.id, settles.month, draft)
                                captureIds.isNotEmpty() -> confirmCapture(captureIds, draft)
                                receives != null -> receive(receives.id, draft)
                                else -> save(draft)
                            }
                        }
                    }
                },
            )
            if (id != 0L && captureIds.isEmpty()) SecondaryButton("Excluir", { confirmingDelete = true })
        }

        if (original != null) {
            if (original.type == TransactionType.EXPENSE && captureIds.isEmpty()) {
                SecondaryButton(
                    "Alguém me deve parte disto",
                    { navigator.open("oweme/${original.id}") },
                    Modifier.padding(top = 12.dp),
                )
            }
            Muted("Origem: ${original.origin.label}")
            if (history.isNotEmpty()) {
                Section("Alterações")
                history.asReversed().forEach {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        val moment = Instant.ofEpochMilli(it.changedAt).atZone(ZoneId.systemDefault()).format(Moment)
                        Text("${it.field}: ${it.before} → ${it.after}", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            moment,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (pickingDate) {
        DayPicker(LocalDate.parse(date), onPick = { date = it.toString() }, onDismiss = { pickingDate = false })
    }
    if (confirmingDelete) {
        ConfirmDialog(
            title = "Excluir lançamento?",
            text = "Ele sai dos saldos e o histórico dele é apagado." +
                " A conta ligada a ele volta a ficar em aberto.".takeIf {
                    ledger.settlements.any { it.transactionId == id }
                }.orEmpty() +
                " O que ele abatia de um valor a receber volta a ficar em aberto.".takeIf {
                    ledger.receivablePayments.any { it.transactionId == id }
                }.orEmpty(),
            confirm = "Excluir",
            onConfirm = {
                confirmingDelete = false
                viewModel.submit { deleteTransaction(id) }
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPicker(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    // O seletor trabalha com a meia-noite em UTC.
    val state = rememberDatePickerState(initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("Usar data") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    ) { DatePicker(state) }
}
