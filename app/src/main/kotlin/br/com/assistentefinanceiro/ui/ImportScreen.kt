package br.com.assistentefinanceiro.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.importing.CsvMapping
import br.com.assistentefinanceiro.domain.importing.ImportTarget
import br.com.assistentefinanceiro.domain.importing.PreviewRow
import br.com.assistentefinanceiro.domain.importing.RowStatus
import br.com.assistentefinanceiro.domain.importing.StatementFile
import br.com.assistentefinanceiro.domain.importing.balanceChange
import br.com.assistentefinanceiro.domain.importing.fallbackHeader
import br.com.assistentefinanceiro.domain.importing.planImport
import br.com.assistentefinanceiro.domain.importing.preview
import br.com.assistentefinanceiro.domain.importing.readRows
import br.com.assistentefinanceiro.domain.ledger.balanceOf
import br.com.assistentefinanceiro.domain.model.ImportBatch
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val RowDay = DateTimeFormatter.ofPattern("dd/MM/yy")
private val BatchMoment = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

private const val KEEP = "keep"
private const val UPDATE = "update"

private fun count(value: Int, one: String, many: String) = "$value ${if (value == 1) one else many}"

private fun String.targetOf(): ImportTarget? = when {
    startsWith("a:") -> ImportTarget(accountId = substringAfter(':').toLong())
    startsWith("c:") -> ImportTarget(cardId = substringAfter(':').toLong())
    else -> null
}

@Composable
fun ImportScreen(ledger: Ledger, viewModel: MainViewModel, navigator: Navigator, onPickStatement: () -> Unit) {
    val picked = viewModel.statement
    val today = LocalDate.now()
    var undoing by rememberSaveable { mutableStateOf(0L) }

    // O que foi escolhido vale para um arquivo; outro arquivo recomeça.
    val fileKey = picked?.id ?: 0L
    val csv = picked?.file as? StatementFile.Csv
    val header = csv?.let { it.guess?.header ?: fallbackHeader(it.table) } ?: -1
    var dateColumn by rememberSaveable(fileKey) { mutableStateOf(csv?.guess?.date ?: -1) }
    var amountColumn by rememberSaveable(fileKey) { mutableStateOf(csv?.guess?.amount ?: -1) }
    var creditColumn by rememberSaveable(fileKey) { mutableStateOf(csv?.guess?.credit ?: -1) }
    var descriptionColumn by rememberSaveable(fileKey) { mutableStateOf(csv?.guess?.description ?: -1) }
    var invert by rememberSaveable(fileKey) { mutableStateOf(csv?.guess?.invert ?: false) }
    // Só se abre sozinho quando o cabeçalho não bastou.
    var showColumns by rememberSaveable(fileKey) { mutableStateOf(csv?.guess == null || csv.guess!!.amount < 0) }

    val statement = remember(picked, dateColumn, amountColumn, creditColumn, descriptionColumn, invert) {
        when (val file = picked?.file) {
            null -> null
            is StatementFile.Ofx -> if (invert) file.statement.inverted() else file.statement
            is StatementFile.Csv ->
                if (dateColumn < 0 || amountColumn < 0 || descriptionColumn < 0) {
                    null
                } else {
                    val mapping = CsvMapping(
                        header, dateColumn, amountColumn, descriptionColumn, file.guess?.id, invert,
                        file.guess?.kind, creditColumn.takeIf { it >= 0 },
                    )
                    readRows(file.table, mapping)
                }
        }
    }

    val isCard = csv?.let { invert } ?: (picked?.file as? StatementFile.Ofx)?.statement?.card ?: false
    var targetKey by rememberSaveable(fileKey) {
        mutableStateOf(
            if (isCard) {
                ledger.cards.singleOrNull()?.let { "c:${it.id}" } ?: ""
            } else {
                ledger.accounts.singleOrNull()?.let { "a:${it.id}" } ?: ""
            },
        )
    }
    val target = targetKey.targetOf()

    // Voltar com um arquivo aberto descarta a prévia e mostra o histórico.
    val leave = { if (picked != null) viewModel.statement = null else navigator.back() }
    BackHandler(enabled = picked != null) { viewModel.statement = null }

    val rows by produceState<List<PreviewRow>?>(null, statement, targetKey, ledger) {
        value = null
        val file = statement
        val destination = targetKey.targetOf()
        if (file != null && destination != null) {
            value = withContext(Dispatchers.Default) { ledger.preview(file, destination, today) }
        }
    }

    // Guarda só o que o usuário mudou, por linha: o resto segue a situação atual de cada uma.
    val reading = "$targetKey|$dateColumn|$amountColumn|$creditColumn|$descriptionColumn|$invert"
    var checkedKeys by rememberSaveable(fileKey, reading) { mutableStateOf(listOf<String>()) }
    var uncheckedKeys by rememberSaveable(fileKey, reading) { mutableStateOf(listOf<String>()) }
    var separateKeys by rememberSaveable(fileKey, reading) { mutableStateOf(listOf<String>()) }
    var balanceChoice by rememberSaveable(fileKey, reading) { mutableStateOf("") }

    val current = rows?.map { if (it.key in separateKeys) it.asSeparate() else it }
    val marked = current.orEmpty().indices.filter { index ->
        val row = current!![index]
        row.importable && row.key !in uncheckedKeys && (row.chosenByDefault || row.key in checkedKeys)
    }.toSet()
    val plan = remember(current, marked) { current?.let { planImport(it, marked) } }
    val change = if (plan != null && target != null) ledger.balanceChange(plan, target, today) else Money(0)
    val toImport = plan?.let { it.create.size + it.convert.size } ?: 0
    val ready = plan != null && (toImport > 0 || plan.link.isNotEmpty()) && (change == Money(0) || balanceChoice.isNotEmpty())

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
            item {
                Spacer(Modifier.height(16.dp))
                ScreenHeader("Importar", leave)
                if (picked == null) {
                    Muted("Escolha um extrato ou fatura em OFX ou CSV. Nada é gravado antes de você conferir.")
                    PrimaryButton("Escolher arquivo", onPickStatement, Modifier.padding(top = 12.dp))
                } else {
                    Muted(picked.name)
                    SecondaryButton("Trocar arquivo", onPickStatement)
                }
                if (csv != null) {
                    val names = csv.table.getOrNull(header).orEmpty()
                    val width = csv.table.maxOfOrNull { it.size } ?: 0
                    val columns = (0 until width).map { it to names.getOrNull(it).orEmpty().ifBlank { "Coluna ${it + 1}" } }
                    Section("Leitura do CSV")
                    if (showColumns) {
                        SelectField("Data", columns, dateColumn) { dateColumn = it }
                        SelectField("Valor ou débito", columns, amountColumn) { amountColumn = it }
                        SelectField("Crédito, se for outra coluna", listOf(-1 to "Não tem") + columns, creditColumn) {
                            creditColumn = it
                        }
                        SelectField("Descrição", columns, descriptionColumn) { descriptionColumn = it }
                    } else {
                        Muted("As colunas de data, valor e descrição foram reconhecidas pelo cabeçalho.")
                        SecondaryButton("Ajustar colunas", { showColumns = true })
                    }
                }
                if (picked != null) {
                    SwitchRow("Gastos aparecem como positivos", "Inverte o sinal dos valores.", invert) { invert = it }
                }
                if (picked != null) {
                    val destinations = ledger.accounts.map { "a:${it.id}" to it.name } +
                        ledger.cards.map { "c:${it.id}" to "Cartão ${it.name}" }
                    if (destinations.isEmpty()) {
                        Muted("Cadastre primeiro a conta ou o cartão deste arquivo, em Ajustes.")
                    } else {
                        SelectField("Este arquivo é de", destinations, targetKey) { targetKey = it }
                    }
                }
                if (statement != null && statement.rejected > 0) {
                    Failure(
                        count(statement.rejected, "linha não pôde ser lida e ficou", "linhas não puderam ser lidas e ficaram") +
                            " de fora.",
                    )
                }
                if (statement != null && statement.skipped > 0) {
                    Muted("${count(statement.skipped, "linha de saldo ignorada", "linhas de saldo ignoradas")}.")
                }
                if (statement != null && target != null && current == null) Muted("Lendo o arquivo…")
                val account = target?.accountId
                if (current != null && account != null && change != Money(0)) {
                    val now = ledger.balanceOf(account, today)
                    Section("Saldo da conta")
                    Choice("Atualizar o saldo para ${(now + change).format()}", balanceChoice == UPDATE) {
                        balanceChoice = UPDATE
                    }
                    Choice("Manter ${now.format()}: ele já inclui estes lançamentos", balanceChoice == KEEP) {
                        balanceChoice = KEEP
                    }
                }
                if (current != null) Section("Prévia, ${count(current.size, "linha", "linhas")}")
            }

            itemsIndexed(current.orEmpty()) { index, row ->
                PreviewLine(row, ledger, index in marked) { checked ->
                    balanceChoice = ""
                    checkedKeys = if (checked) checkedKeys + row.key else checkedKeys - row.key
                    uncheckedKeys = if (checked) uncheckedKeys - row.key else uncheckedKeys + row.key
                }
                if (row.status == RowStatus.OWN_TRANSFER) {
                    SecondaryButton("Não é transferência", {
                        balanceChoice = ""
                        separateKeys = separateKeys + row.key
                    })
                }
            }

            item {
                if (picked == null && ledger.imports.isNotEmpty()) Section("Importações anteriores")
                if (picked == null) {
                    ledger.imports.sortedByDescending { it.importedAt }.forEach { batch ->
                        BatchRow(batch, ledger) { undoing = batch.id }
                    }
                }
            }
        }
        if (picked != null) {
            if (plan != null && change != Money(0) && balanceChoice.isEmpty()) {
                Box(Modifier.padding(horizontal = 20.dp)) { Muted("Escolha o que fazer com o saldo para continuar.") }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Alignment.CenterEnd) {
                PrimaryButton(
                    when {
                        toImport > 0 -> "Importar $toImport"
                        plan?.link.isNullOrEmpty() -> "Nada a importar"
                        else -> "Concluir sem lançar"
                    },
                    enabled = ready && !viewModel.busy,
                    onClick = {
                        val accepted = plan ?: return@PrimaryButton
                        val destination = target ?: return@PrimaryButton
                        val batch = ImportBatch(
                            importedAt = System.currentTimeMillis(),
                            fileName = picked.name,
                            accountId = destination.accountId,
                            cardId = destination.cardId,
                        )
                        viewModel.importStatement(batch, accepted, balanceChoice == KEEP)
                    },
                )
            }
        }
    }

    if (undoing != 0L) {
        val created = ledger.importItems.count { it.batchId == undoing && it.created }
        val changed = ledger.importItems.count { it.batchId == undoing && it.previous != null }
        ConfirmDialog(
            title = "Desfazer importação?",
            text = "Serão excluídos ${count(created, "lançamento criado", "lançamentos criados")} por ela, " +
                "inclusive o que você editou depois." +
                if (changed > 0) " Voltam a ser como eram, sem as edições posteriores: $changed." else "",
            confirm = "Desfazer",
            onConfirm = {
                val id = undoing
                undoing = 0L
                viewModel.run(onDone = { viewModel.message = "Importação desfeita." }) { undoImport(id) }
            },
            onDismiss = { undoing = 0L },
        )
    }
}

@Composable
private fun PreviewLine(row: PreviewRow, ledger: Ledger, checked: Boolean, onCheck: (Boolean) -> Unit) {
    val draft = row.draft
    val account = ledger.accounts.firstOrNull { it.id == row.match?.accountId }
    val detail = if (draft.type == TransactionType.TRANSFER && account != null) {
        "${row.status.label}, com ${account.name}"
    } else {
        "${row.status.label}, ${draft.type.label.lowercase()}"
    }
    val value = row.row.amount.format()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(checked, enabled = row.importable, role = Role.Checkbox, onValueChange = onCheck)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked && row.importable, onCheckedChange = null, enabled = row.importable)
        Column(Modifier.weight(1f)) {
            Text(row.row.description.ifBlank { "Sem descrição" }, style = MaterialTheme.typography.bodyLarge)
            Text(
                "${row.row.date.format(RowDay)}, $detail",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun Choice(text: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun BatchRow(batch: ImportBatch, ledger: Ledger, onUndo: () -> Unit) {
    val place = ledger.accounts.firstOrNull { it.id == batch.accountId }?.name
        ?: ledger.cards.firstOrNull { it.id == batch.cardId }?.name.orEmpty()
    val created = ledger.importItems.count { it.batchId == batch.id && it.created }
    val moment = Instant.ofEpochMilli(batch.importedAt).atZone(ZoneId.systemDefault()).format(BatchMoment)
    ListRow(
        title = batch.fileName,
        subtitle = "$moment, $place, ${count(created, "criado", "criados")}",
        value = "Desfazer",
        onClick = onUndo,
    )
}
