package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.model.Budget
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.BudgetStatus
import br.com.assistentefinanceiro.domain.planning.BudgetUsage
import br.com.assistentefinanceiro.domain.planning.budgetFor
import br.com.assistentefinanceiro.domain.planning.budgetHistory
import br.com.assistentefinanceiro.domain.planning.budgetName
import br.com.assistentefinanceiro.domain.planning.budgetUsage
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val Month = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PtBr)

/** Rota de um orçamento novo; 0 é o geral e os demais, a categoria. */
private const val NEW_BUDGET = -1L
private const val GENERAL = 0L

internal fun monthLabel(month: YearMonth) = month.format(Month).replaceFirstChar { it.titlecase(PtBr) }

/** Barra horizontal com o zero à esquerda; acima de 100% fica cheia, na cor de atenção. */
@Composable
internal fun ProgressBar(percent: Int, description: String, color: Color = MaterialTheme.colorScheme.primary) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.outlineVariant)
            .semantics { contentDescription = description },
    ) {
        val share = percent.coerceIn(0, 100) / 100f
        if (share > 0f) Box(Modifier.fillMaxWidth(share).fillMaxHeight().background(color))
    }
}

internal fun BudgetUsage.spentText() = "${used.format()} de ${planned.format()}, $percent%"

@Composable
internal fun BudgetRow(usage: BudgetUsage, name: String, onClick: () -> Unit) {
    val alert = usage.status == BudgetStatus.OVER
    ListRow(
        title = name,
        subtitle = listOfNotNull(
            usage.spentText(),
            if (usage.remaining < Money(0)) {
                "Passou ${(-usage.remaining).format()}"
            } else {
                "Restam ${usage.remaining.format()}"
            },
            usage.projected?.let { "Projeção estimada para o fim do mês: ${it.format()}" },
            usage.status.label.replaceFirstChar { it.uppercase() }.takeIf { usage.status != BudgetStatus.WITHIN },
        ).joinToString("\n"),
        onClick = onClick,
    ) {
        ProgressBar(
            usage.percent,
            "$name: ${usage.percent}% usado",
            if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
fun BudgetsScreen(ledger: Ledger, navigator: Navigator) {
    val today = LocalDate.now()
    val month = YearMonth.from(today)
    Screen(
        title = "Orçamentos",
        onBack = navigator.back,
        action = { PrimaryButton("Novo orçamento", { navigator.open("budget/$NEW_BUDGET") }) },
    ) {
        Muted(monthLabel(month))
        val usage = ledger.budgetUsage(month, today)
        if (usage.isEmpty()) {
            Muted("Nenhum orçamento neste mês. Defina um teto geral ou de uma categoria.")
        }
        usage.forEach {
            BudgetRow(it, ledger.budgetName(it.categoryId)) {
                navigator.open("budget/${it.categoryId ?: GENERAL}")
            }
        }
    }
}

@Composable
fun BudgetFormScreen(route: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val today = LocalDate.now()
    val month = YearMonth.from(today)
    var chosen by rememberSaveable { mutableStateOf(if (route == NEW_BUDGET) GENERAL else route) }
    val categoryId = chosen.takeIf { it != GENERAL }
    val current = ledger.budgetFor(categoryId, month)
    var amount by rememberSaveable { mutableStateOf(current?.amount?.editable() ?: "") }
    var recurring by rememberSaveable { mutableStateOf(current?.recurring ?: true) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    val value = Money.parseBrl(amount)?.takeIf { it > Money(0) }

    Screen(
        title = if (route == NEW_BUDGET) "Novo orçamento" else "Orçamento",
        onBack = navigator.back,
    ) {
        if (route == NEW_BUDGET) {
            val options = listOf(GENERAL to "Geral, todos os gastos") + ledger.categories.map { it.id to it.name }
            SelectField("Para", options, chosen) {
                chosen = it
                val found = ledger.budgetFor(it.takeIf { id -> id != GENERAL }, month)
                amount = found?.amount?.editable() ?: ""
                recurring = found?.recurring ?: true
            }
        } else {
            Muted(ledger.budgetName(categoryId))
        }
        Field("Valor por mês (R$)", amount, { amount = it }, keyboard = KeyboardType.Decimal)
        // O que passa a valer depois, se este for só deste mês.
        val after = ledger.copy(budgets = ledger.budgets.filterNot { it.categoryId == categoryId && it.month == month })
            .budgetFor(categoryId, month.plusMonths(1))
        val single = "Desligado, vale só em ${monthLabel(month)}." +
            after?.let { " Depois volta a valer ${it.amount.format()}." }.orEmpty()
        SwitchRow("Repetir nos próximos meses", single, recurring) {
            recurring = it
        }
        if (attempted && value == null) Failure("Informe um valor maior que zero.")
        PrimaryButton(
            "Salvar",
            enabled = !viewModel.busy,
            modifier = Modifier.padding(top = 16.dp),
            onClick = {
                attempted = true
                if (value != null) {
                    viewModel.submit {
                        save(Budget(categoryId = categoryId, month = month, amount = value, recurring = recurring))
                    }
                }
            },
        )
        if (current != null) {
            SecondaryButton(
                "Encerrar este orçamento",
                {
                    viewModel.submit {
                        save(Budget(categoryId = categoryId, month = month, amount = Money(0)))
                    }
                },
                Modifier.padding(top = 8.dp),
            )
            Muted("Encerrar tira o orçamento deste mês em diante; os meses anteriores continuam no histórico.")
        }

        val history = ledger.budgetHistory(categoryId, month, today)
        if (history.isNotEmpty()) {
            Section("Meses anteriores")
            history.asReversed().forEach { (past, usage) ->
                ListRow(
                    title = monthLabel(past),
                    subtitle = "${usage.spentText()}, ${usage.status.label}",
                )
            }
        }
    }
}
