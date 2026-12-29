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
import br.com.assistentefinanceiro.domain.ledger.validate
import br.com.assistentefinanceiro.domain.model.HistoryEntry
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.Instant
import java.time.LocalDate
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
fun TransactionFormScreen(id: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val original = remember(id) { ledger.transactions.firstOrNull { it.id == id } }
    val initialSource = original?.let { it.accountId?.let(::accountKey) ?: it.cardId?.let(::cardKey) }
        ?: ledger.accounts.firstOrNull()?.let { accountKey(it.id) }
        ?: ledger.cards.firstOrNull()?.let { cardKey(it.id) }
        ?: ""
    val initialDestination = when (original?.type) {
        TransactionType.TRANSFER -> original.toAccountId?.let(::accountKey)
        TransactionType.CARD_PAYMENT -> original.cardId?.let(::cardKey)
        else -> null
    } ?: ""

    var type by rememberSaveable { mutableStateOf(original?.type ?: TransactionType.EXPENSE) }
    var amount by rememberSaveable { mutableStateOf(original?.amount?.editable() ?: "") }
    var date by rememberSaveable { mutableStateOf((original?.date ?: LocalDate.now()).toString()) }
    var description by rememberSaveable { mutableStateOf(original?.description ?: "") }
    var source by rememberSaveable { mutableStateOf(initialSource) }
    var destination by rememberSaveable { mutableStateOf(initialDestination) }
    var category by rememberSaveable { mutableStateOf(original?.categoryId ?: NONE) }
    var splitting by rememberSaveable { mutableStateOf(original?.splits?.isNotEmpty() == true) }
    var parts by rememberSaveable {
        mutableStateOf(
            original?.splits?.map { part(it.categoryId ?: NONE, it.amount.editable()) }
                ?.let { ArrayList(it) }
                ?.takeIf { it.isNotEmpty() }
                ?: arrayListOf(part(NONE, ""), part(NONE, "")),
        )
    }
    var notes by rememberSaveable { mutableStateOf(original?.notes ?: "") }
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
    )
    val errors = ledger.validate(draft)

    Screen(title = if (id == 0L) "Novo lançamento" else "Lançamento", onBack = navigator.back) {
        if (ledger.accounts.isEmpty() && ledger.cards.isEmpty()) {
            Muted("Cadastre uma conta ou um cartão antes de registrar.")
            PrimaryButton("Adicionar conta", { navigator.open("account/0") }, Modifier.padding(top = 16.dp))
            return@Screen
        }
        SelectField("Tipo", TransactionType.entries.map { it to it.label }, type) { type = it }
        Field("Valor (R$)", amount, { amount = it }, keyboard = KeyboardType.Decimal)
        PickerField("Data", LocalDate.parse(date).format(Day)) { pickingDate = true }
        Field("Descrição", description, { description = it })
        SelectField(if (type == TransactionType.INCOME) "Entrou em" else "Saiu de", sources, from) { source = it }
        if (destinations.isNotEmpty()) {
            SelectField("Para", destinations, to) { destination = it }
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
            errors.forEach {
                Text(
                    it.message,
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
                    if (errors.isEmpty()) viewModel.submit { save(draft) }
                },
            )
            if (id != 0L) SecondaryButton("Excluir", { confirmingDelete = true })
        }

        if (original != null) {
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
            text = "Ele sai dos saldos e o histórico dele é apagado.",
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
private fun DayPicker(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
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
