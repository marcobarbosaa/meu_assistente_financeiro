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
import br.com.assistentefinanceiro.domain.model.Goal
import br.com.assistentefinanceiro.domain.model.GoalEntry
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.goalProgress
import br.com.assistentefinanceiro.domain.planning.validate
import br.com.assistentefinanceiro.domain.planning.validateEntry
import java.time.LocalDate

private const val NO_ACCOUNT = 0L

@Composable
internal fun GoalRow(goal: Goal, ledger: Ledger, today: LocalDate, onClick: () -> Unit) {
    val progress = ledger.goalProgress(goal, today)
    ListRow(
        title = goal.name,
        subtitle = "${progress.saved.format()} de ${goal.target.format()}, ${progress.percent}%",
        onClick = onClick,
    ) {
        ProgressBar(progress.percent, "${goal.name}: ${progress.percent}% guardado")
    }
}

@Composable
fun GoalsScreen(ledger: Ledger, navigator: Navigator) {
    val today = LocalDate.now()
    Screen(
        title = "Metas",
        onBack = navigator.back,
        action = { PrimaryButton("Nova meta", { navigator.open("editgoal/0") }) },
    ) {
        if (ledger.goals.isEmpty()) Muted("Nenhuma meta. Reserva de emergência costuma ser a primeira.")
        ledger.goals.forEach { goal -> GoalRow(goal, ledger, today) { navigator.open("goal/${goal.id}") } }
    }
}

@Composable
fun GoalScreen(id: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val today = LocalDate.now()
    val goal = ledger.goals.firstOrNull { it.id == id }
    var amount by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    // Um segundo toque antes de gravar não vira um segundo aporte.
    var saving by remember { mutableStateOf(false) }

    Screen(title = goal?.name ?: "Meta", onBack = navigator.back) {
        if (goal == null) {
            Muted("Esta meta não existe mais.")
            return@Screen
        }
        val progress = ledger.goalProgress(goal, today)
        ProgressBar(progress.percent, "${progress.percent}% guardado")
        AmountLine("Guardado", progress.saved, emphasis = true)
        AmountLine("Valor desejado", goal.target)
        AmountLine("Falta", progress.remaining)
        if (progress.remaining == Money(0)) Muted("Meta alcançada.")
        goal.deadline?.let { Muted("Prazo: ${it.format(FullDay)}") }
        progress.neededPerMonth?.let { Muted("Para chegar no prazo: ${it.format()} por mês.") }
        if (progress.forecast == null && goal.monthly == null && progress.remaining > Money(0)) {
            Muted("Sem previsão: informe a contribuição mensal, ou guarde em dois meses diferentes.")
        }
        progress.forecast?.let {
            val basis = if (goal.monthly != null) "com a contribuição mensal informada" else "no ritmo dos últimos 3 meses"
            Muted("Previsão estimada: ${monthLabel(it)}, $basis.")
        }

        Section("Guardar ou retirar")
        Field("Valor (R$)", amount, { amount = it }, keyboard = KeyboardType.Decimal)
        val value = Money.parseBrl(amount)?.takeIf { it > Money(0) }

        fun register(signed: Money?) {
            if (saving) return
            val entry = GoalEntry(goalId = id, amount = signed ?: Money(0), date = today)
            val errors = ledger.validateEntry(entry)
            if (errors.isEmpty()) {
                saving = true
                viewModel.run(
                    onDone = {
                        amount = ""
                        saving = false
                    },
                    onError = { saving = false },
                ) { add(entry) }
            } else {
                viewModel.message = errors.joinToString(" ") { it.message }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
            PrimaryButton("Guardar", { register(value) })
            SecondaryButton("Retirar", { register(value?.let { -it }) })
        }
        Muted("Isto não cria lançamento. Se o dinheiro mudou de conta, registre a transferência à parte.")
        if (goal.accountId == null) {
            Muted("Se ele for para uma conta fora do saldo livre, informe qual em Editar meta, para não descontar duas vezes.")
        }

        val entries = ledger.goalEntries.filter { it.goalId == id }.sortedByDescending { it.date }
        if (entries.isNotEmpty()) {
            Section("Histórico")
            entries.forEach {
                ListRow(
                    title = if (it.amount > Money(0)) "Aporte" else "Retirada",
                    subtitle = it.date.format(FullDay),
                    value = it.amount.format(),
                    onClick = { removing = it.id },
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Editar meta", { navigator.open("editgoal/$id") })
            SecondaryButton("Excluir", { deleting = true })
        }
    }

    removing?.let { entryId ->
        ConfirmDialog(
            title = "Excluir este registro?",
            text = "O valor guardado é recalculado.",
            confirm = "Excluir",
            onConfirm = {
                removing = null
                viewModel.run { deleteGoalEntry(entryId) }
            },
            onDismiss = { removing = null },
        )
    }
    if (deleting) {
        ConfirmDialog(
            title = "Excluir meta?",
            text = "O histórico de aportes sai junto e o valor deixa de ficar reservado.",
            confirm = "Excluir",
            onConfirm = {
                deleting = false
                viewModel.submit { deleteGoal(id) }
            },
            onDismiss = { deleting = false },
        )
    }
}

@Composable
fun GoalFormScreen(id: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val original = remember(id) { ledger.goals.firstOrNull { it.id == id } }
    var name by rememberSaveable { mutableStateOf(original?.name ?: "") }
    var target by rememberSaveable { mutableStateOf(original?.target?.editable() ?: "") }
    var dated by rememberSaveable { mutableStateOf(original?.deadline != null) }
    var deadline by rememberSaveable {
        mutableStateOf((original?.deadline ?: LocalDate.now().plusMonths(12)).toString())
    }
    var monthly by rememberSaveable { mutableStateOf(original?.monthly?.editable() ?: "") }
    var account by rememberSaveable { mutableStateOf(original?.accountId ?: NO_ACCOUNT) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }

    val draft = Goal(
        id = id,
        name = name.trim(),
        target = Money.parseBrl(target) ?: Money(0),
        deadline = LocalDate.parse(deadline).takeIf { dated },
        // Texto inválido vira zero, para ser recusado em vez de ignorado.
        monthly = if (monthly.isBlank()) null else Money.parseBrl(monthly) ?: Money(0),
        accountId = account.takeIf { chosen -> ledger.accounts.any { it.id == chosen } },
    )
    val errors = draft.validate()

    Screen(title = if (id == 0L) "Nova meta" else "Editar meta", onBack = navigator.back) {
        Field("Nome", name, { name = it })
        Field("Valor desejado (R$)", target, { target = it }, keyboard = KeyboardType.Decimal)
        SwitchRow("Tem prazo", "Calcula quanto guardar por mês.", dated) { dated = it }
        if (dated) PickerField("Prazo", LocalDate.parse(deadline).format(FullDay)) { picking = true }
        Field("Contribuição por mês (opcional)", monthly, { monthly = it }, keyboard = KeyboardType.Decimal)
        SelectField(
            "Onde o dinheiro fica",
            listOf(NO_ACCOUNT to "Não informado") + ledger.accounts.map { it.id to it.name },
            account,
        ) { account = it }
        Muted("O valor guardado sai do saldo livre, a não ser que fique numa conta que já não entra nele.")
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

    if (picking) {
        DayPicker(LocalDate.parse(deadline), onPick = { deadline = it.toString() }, onDismiss = { picking = false })
    }
}
