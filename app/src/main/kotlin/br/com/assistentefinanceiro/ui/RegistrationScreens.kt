package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Category
import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money

@Composable
fun AccountsScreen(ledger: Ledger, navigator: Navigator) {
    Screen(
        title = "Contas",
        onBack = navigator.back,
        action = { PrimaryButton("Adicionar conta", { navigator.open("account/0") }) },
    ) {
        if (ledger.accounts.isEmpty()) Muted("Nenhuma conta cadastrada.")
        ledger.accounts.forEach {
            ListRow(it.name, Institution.labelOf(it.institutionId), onClick = { navigator.open("account/${it.id}") })
        }
    }
}

@Composable
fun CardsScreen(ledger: Ledger, navigator: Navigator) {
    Screen(
        title = "Cartões",
        onBack = navigator.back,
        action = { PrimaryButton("Adicionar cartão", { navigator.open("card/0") }) },
    ) {
        if (ledger.cards.isEmpty()) Muted("Nenhum cartão cadastrado.")
        ledger.cards.forEach {
            ListRow(
                it.name,
                "${Institution.labelOf(it.institutionId)}, fecha dia ${it.closingDay}, vence dia ${it.dueDay}",
                onClick = { navigator.open("card/${it.id}") },
            )
        }
    }
}

@Composable
private fun InstitutionField(selected: String, onSelect: (String) -> Unit) {
    SelectField("Instituição", Institution.entries.map { it.id to it.label }, selected, onSelect)
}

@Composable
private fun SaveAndDelete(saving: Boolean, onSave: () -> Unit, onDelete: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
        PrimaryButton("Salvar", onSave, enabled = !saving)
        if (onDelete != null) SecondaryButton("Excluir", onDelete)
    }
}

@Composable
fun AccountFormScreen(id: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val original = remember(id) { ledger.accounts.firstOrNull { it.id == id } }
    var institution by rememberSaveable { mutableStateOf(original?.institutionId ?: Institution.INTER.id) }
    var name by rememberSaveable { mutableStateOf(original?.name ?: "") }
    var opening by rememberSaveable { mutableStateOf(original?.openingBalance?.editable() ?: "") }
    var inFree by rememberSaveable { mutableStateOf(original?.inFreeBalance ?: true) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }

    val balance = if (opening.isBlank()) Money(0) else Money.parseBrl(opening)

    Screen(title = if (id == 0L) "Nova conta" else "Conta", onBack = navigator.back) {
        InstitutionField(institution) { institution = it }
        Field("Nome", name, { name = it }, error = "Informe um nome.".takeIf { attempted && name.isBlank() })
        Field(
            "Saldo inicial (R$)",
            opening,
            { opening = it },
            keyboard = KeyboardType.Decimal,
            error = "Valor inválido. Exemplo: 1.234,56".takeIf { balance == null },
        )
        SwitchRow("Contar no saldo livre", "Desligue para dinheiro guardado.", inFree) { inFree = it }
        SaveAndDelete(
            saving = viewModel.busy,
            onSave = {
                attempted = true
                if (name.isNotBlank() && balance != null) {
                    viewModel.submit { save(Account(id, institution, name.trim(), balance, inFree)) }
                }
            },
            onDelete = if (id == 0L) null else ({ confirmingDelete = true }),
        )
    }

    if (confirmingDelete) {
        ConfirmDialog(
            title = "Excluir conta?",
            // A meta sem conta passa a contar como dinheiro dentro do saldo livre.
            text = "Só é possível excluir uma conta sem lançamentos." +
                ledger.goals.filter { it.accountId == id && ledger.accounts.any { a -> a.id == id && !a.inFreeBalance } }
                    .joinToString("") { " O guardado da meta ${it.name} passa a descontar do saldo livre." },
            confirm = "Excluir",
            onConfirm = {
                confirmingDelete = false
                viewModel.submit {
                    check(deleteAccount(id)) { "Esta conta tem lançamentos e não foi excluída." }
                }
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

private fun String.day(): Int? = toIntOrNull()?.takeIf { it in 1..31 }

@Composable
fun CardFormScreen(id: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val original = remember(id) { ledger.cards.firstOrNull { it.id == id } }
    var institution by rememberSaveable { mutableStateOf(original?.institutionId ?: Institution.NUBANK.id) }
    var name by rememberSaveable { mutableStateOf(original?.name ?: "") }
    var limit by rememberSaveable { mutableStateOf(original?.limit?.editable() ?: "") }
    var closing by rememberSaveable { mutableStateOf(original?.closingDay?.toString() ?: "") }
    var due by rememberSaveable { mutableStateOf(original?.dueDay?.toString() ?: "") }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }

    val parsedLimit = Money.parseBrl(limit)?.takeIf { it >= Money(0) }
    val limitOk = limit.isBlank() || parsedLimit != null
    val dayError = "Dia de 1 a 31."

    Screen(title = if (id == 0L) "Novo cartão" else "Cartão", onBack = navigator.back) {
        InstitutionField(institution) { institution = it }
        Field("Nome", name, { name = it }, error = "Informe um nome.".takeIf { attempted && name.isBlank() })
        Field(
            "Limite (R$, opcional)",
            limit,
            { limit = it },
            keyboard = KeyboardType.Decimal,
            error = "Valor inválido. Exemplo: 5.000,00".takeIf { !limitOk },
        )
        Field(
            "Dia de fechamento",
            closing,
            { closing = it },
            keyboard = KeyboardType.Number,
            error = dayError.takeIf { attempted && closing.day() == null },
        )
        Field(
            "Dia de vencimento",
            due,
            { due = it },
            keyboard = KeyboardType.Number,
            error = dayError.takeIf { attempted && due.day() == null },
        )
        Muted("Não informe número, senha ou CVV do cartão.")
        if (ledger.transactions.any { it.cardId == id }) {
            Muted("Mudar fechamento ou vencimento recalcula as faturas, inclusive as antigas.")
        }
        SaveAndDelete(
            saving = viewModel.busy,
            onSave = {
                attempted = true
                val closingDay = closing.day()
                val dueDay = due.day()
                if (name.isNotBlank() && limitOk && closingDay != null && dueDay != null) {
                    viewModel.submit { save(Card(id, institution, name.trim(), parsedLimit, closingDay, dueDay)) }
                }
            },
            onDelete = if (id == 0L) null else ({ confirmingDelete = true }),
        )
    }

    if (confirmingDelete) {
        ConfirmDialog(
            title = "Excluir cartão?",
            text = "Só é possível excluir um cartão sem lançamentos.",
            confirm = "Excluir",
            onConfirm = {
                confirmingDelete = false
                viewModel.submit {
                    check(deleteCard(id)) { "Este cartão tem lançamentos e não foi excluído." }
                }
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

@Composable
fun CategoriesScreen(ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    var newName by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var editedName by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }

    fun taken(name: String, exceptId: Long = 0) =
        ledger.categories.any { it.id != exceptId && it.name.equals(name.trim(), ignoreCase = true) }

    Screen(title = "Categorias", onBack = navigator.back) {
        Field("Nova categoria", newName, { newName = it }, error = "Já existe.".takeIf { taken(newName) })
        SecondaryButton("Adicionar categoria", {
            val name = newName.trim()
            if (name.isNotEmpty() && !taken(name)) {
                newName = ""
                viewModel.run { save(Category(name = name)) }
            }
        })
        Column(Modifier.padding(top = 16.dp)) {
            ledger.categories.sortedBy { it.name.lowercase(PtBr) }.forEach {
                ListRow(it.name, onClick = {
                    editing = it.id
                    editedName = it.name
                })
            }
        }
    }

    editing?.let { id ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Editar categoria") },
            text = {
                Column {
                    Field("Nome", editedName, { editedName = it }, error = "Já existe.".takeIf { taken(editedName, id) })
                    TextButton(onClick = {
                        editing = null
                        deleting = id
                    }) { Text("Excluir") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = editedName.trim()
                    if (name.isNotEmpty() && !taken(name, id)) {
                        editing = null
                        viewModel.run { save(Category(id, name)) }
                    }
                }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancelar") } },
        )
    }

    deleting?.let { id ->
        ConfirmDialog(
            title = "Excluir categoria?",
            text = "Os lançamentos dela ficam sem categoria e os orçamentos dela são excluídos. Não dá para desfazer.",
            confirm = "Excluir",
            onConfirm = {
                deleting = null
                viewModel.run { deleteCategory(id) }
            },
            onDismiss = { deleting = null },
        )
    }
}
