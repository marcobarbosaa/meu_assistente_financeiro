package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.domain.ledger.TransactionFilter
import br.com.assistentefinanceiro.domain.ledger.search
import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private enum class Period(val label: String) {
    ALL("Todo o período"),
    THIS_MONTH("Este mês"),
    LAST_MONTH("Mês passado"),
    LAST_90_DAYS("Últimos 90 dias");

    fun range(today: LocalDate): Pair<LocalDate?, LocalDate?> = when (this) {
        ALL -> null to null
        THIS_MONTH -> YearMonth.from(today).let { it.atDay(1) to it.atEndOfMonth() }
        LAST_MONTH -> YearMonth.from(today).minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
        LAST_90_DAYS -> today.minusDays(89) to today
    }
}

private val DayHeader = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", PtBr)

private fun dayLabel(day: LocalDate, today: LocalDate) = when (day) {
    today -> "Hoje"
    today.minusDays(1) -> "Ontem"
    else -> day.format(DayHeader).replaceFirstChar { it.titlecase(PtBr) }
}

/** Saldo do dia: transferências e pagamentos de fatura não entram. */
private fun net(items: List<Transaction>): Money = items.fold(Money(0)) { total, item ->
    when (item.type) {
        TransactionType.INCOME, TransactionType.REFUND -> total + item.amount
        TransactionType.EXPENSE -> total - item.amount
        else -> total
    }
}

@Composable
fun TransactionsScreen(ledger: Ledger, navigator: Navigator) {
    var text by rememberSaveable { mutableStateOf("") }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var period by rememberSaveable { mutableStateOf(Period.ALL) }
    var institution by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<Long?>(null) }
    var card by rememberSaveable { mutableStateOf<Long?>(null) }
    var type by rememberSaveable { mutableStateOf<TransactionType?>(null) }

    val today = LocalDate.now()
    val (from, to) = period.range(today)
    val filter = TransactionFilter(text, from, to, institution, category, card, type)
    val days = remember(ledger, filter) { ledger.search(filter).groupBy { it.date }.toList() }
    val active = filter != TransactionFilter(text = text)

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(
                        "Transações",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    TextButton(onClick = { filtering = !filtering }) {
                        Text(if (filtering) "Fechar filtros" else if (active) "Filtros ativos" else "Filtrar")
                    }
                }
                Field("Buscar nome ou valor", text, { text = it })
                if (filtering) {
                    SelectField("Período", Period.entries.map { it to it.label }, period) { period = it }
                    SelectField<String?>(
                        "Instituição",
                        listOf(null to "Todas") + Institution.entries.map { it.id to it.label },
                        institution,
                    ) { institution = it }
                    SelectField<Long?>(
                        "Categoria",
                        listOf(null to "Todas") + ledger.categories.map { it.id to it.name },
                        category,
                    ) { category = it }
                    SelectField<Long?>("Cartão", listOf(null to "Todos") + ledger.cards.map { it.id to it.name }, card) {
                        card = it
                    }
                    SelectField<TransactionType?>(
                        "Tipo",
                        listOf(null to "Todos") + TransactionType.entries.map { it to it.label },
                        type,
                    ) { type = it }
                    TextButton(onClick = {
                        period = Period.ALL
                        institution = null
                        category = null
                        card = null
                        type = null
                    }) { Text("Limpar filtros") }
                }
                if (days.isEmpty()) {
                    Muted(
                        if (ledger.transactions.isEmpty()) "Nenhum lançamento registrado."
                        else "Nada encontrado com essa busca e esses filtros.",
                    )
                }
            }
            days.forEach { (day, items) ->
                item(key = "day-$day") {
                    Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.SpaceBetween) {
                        val color = MaterialTheme.colorScheme.onSurfaceVariant
                        Text(dayLabel(day, today), style = MaterialTheme.typography.bodySmall, color = color)
                        Text(net(items).format(), style = MaterialTheme.typography.bodySmall, color = color)
                    }
                }
                items(items, key = { it.id }) { item ->
                    TransactionRow(item, ledger) { navigator.open("tx/${item.id}") }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Alignment.CenterEnd) {
            PrimaryButton("Registrar", { navigator.open("tx/0") })
        }
    }
}
