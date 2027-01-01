package br.com.assistentefinanceiro.ui

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import br.com.assistentefinanceiro.domain.ledger.TransactionFilter
import br.com.assistentefinanceiro.domain.ledger.availableLimit
import br.com.assistentefinanceiro.domain.ledger.balanceOf
import br.com.assistentefinanceiro.domain.ledger.monthSummary
import br.com.assistentefinanceiro.domain.ledger.outstandingOf
import br.com.assistentefinanceiro.domain.ledger.search
import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.planning.BudgetStatus
import br.com.assistentefinanceiro.domain.planning.budgetName
import br.com.assistentefinanceiro.domain.planning.budgetUsage
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

val PtBr: Locale = Locale.forLanguageTag("pt-BR")

private const val GOALS_SHOWN = 3

@Composable
fun HomeScreen(ledger: Ledger, navigator: Navigator) {
    val today = LocalDate.now()
    val month = today.month.getDisplayName(TextStyle.FULL_STANDALONE, PtBr)
        .replaceFirstChar { it.titlecase(PtBr) }
    val empty = ledger.accounts.isEmpty() && ledger.cards.isEmpty()

    Screen(
        title = month,
        action = if (empty) null else ({ PrimaryButton("Registrar", { navigator.open("tx/0") }) }),
    ) {
        val pending = ledger.captures.count { it.pending }
        if (pending > 0) {
            ListRow(
                title = "$pending para revisar",
                subtitle = "Capturadas das notificações do banco",
                onClick = { navigator.open("review") },
            )
        }
        if (empty) {
            Muted("Nenhuma conta cadastrada. Comece por uma conta e o saldo dela.")
            PrimaryButton("Adicionar conta", { navigator.open("account/0") }, Modifier.padding(top = 16.dp))
            return@Screen
        }

        FreeBalanceSection(ledger, today, navigator)

        val budgets = ledger.budgetUsage(YearMonth.from(today), today).filter { it.status != BudgetStatus.WITHIN }
        if (budgets.isNotEmpty()) {
            Section("Orçamentos no limite")
            budgets.forEach { BudgetRow(it, ledger.budgetName(it.categoryId)) { navigator.open("budgets/0") } }
        }
        if (ledger.goals.isNotEmpty()) {
            Section("Metas")
            ledger.goals.take(GOALS_SHOWN).forEach { goal ->
                GoalRow(goal, ledger, today) { navigator.open("goal/${goal.id}") }
            }
        }

        val summary = ledger.monthSummary(YearMonth.from(today))
        Section("No mês")
        AmountLine("Receitas", summary.income)
        AmountLine("Despesas", summary.expenses)
        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        AmountLine("Resultado", summary.result, emphasis = true)

        if (ledger.accounts.isNotEmpty()) {
            Section("Contas")
            ledger.accounts.forEach {
                ListRow(
                    title = it.name,
                    subtitle = Institution.labelOf(it.institutionId),
                    value = ledger.balanceOf(it.id, today).format(),
                    onClick = { navigator.open("account/${it.id}") },
                )
            }
        }

        if (ledger.cards.isNotEmpty()) {
            Section("Cartões, em aberto")
            ledger.cards.forEach { card ->
                val available = ledger.availableLimit(card, today)
                ListRow(
                    title = card.name,
                    subtitle = available?.let { "Limite disponível estimado ${it.format()}" }
                        ?: "Limite não informado",
                    value = ledger.outstandingOf(card.id, today).format(),
                    onClick = { navigator.open("invoices/${card.id}") },
                )
            }
        }

        val recent = ledger.search(TransactionFilter()).take(5)
        if (recent.isNotEmpty()) {
            Section("Últimos lançamentos")
            recent.forEach { item -> TransactionRow(item, ledger) { navigator.open("tx/${item.id}") } }
        }
    }
}
