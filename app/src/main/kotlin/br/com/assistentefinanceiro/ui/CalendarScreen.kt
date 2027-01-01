package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.planning.CalendarEntry
import br.com.assistentefinanceiro.domain.planning.CalendarKind
import br.com.assistentefinanceiro.domain.planning.calendar
import br.com.assistentefinanceiro.planning.PlanningSettings
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private enum class CalendarView(val label: String) { DAY("Dia"), WEEK("Semana"), MONTH("Mês") }

private val DayHeading = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", PtBr)
private val MonthHeading = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PtBr)

private fun CalendarEntry.describe(today: LocalDate) = listOfNotNull(
    kind.label,
    (if (incoming) "recebido" else "pago").takeIf { done && kind != CalendarKind.CLOSING },
    "atrasado".takeIf {
        !done && date < today && kind in listOf(CalendarKind.PAYABLE, CalendarKind.BOLETO, CalendarKind.INVOICE)
    },
    "estimado".takeIf { estimated },
).joinToString(", ")

@Composable
fun CalendarScreen(ledger: Ledger, navigator: Navigator) {
    val context = LocalContext.current
    val payday = remember { PlanningSettings(context).load().payday }
    val today = LocalDate.now()
    var view by rememberSaveable { mutableStateOf(CalendarView.MONTH) }
    var anchor by rememberSaveable { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(anchor)

    val (from, to) = when (view) {
        CalendarView.DAY -> date to date
        CalendarView.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { it to it.plusDays(6) }
        CalendarView.MONTH -> date.withDayOfMonth(1) to date.withDayOfMonth(date.lengthOfMonth())
    }
    fun move(steps: Long) {
        anchor = when (view) {
            CalendarView.DAY -> date.plusDays(steps)
            CalendarView.WEEK -> date.plusWeeks(steps)
            CalendarView.MONTH -> date.plusMonths(steps)
        }.toString()
    }

    Screen(title = "Calendário", onBack = navigator.back) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            CalendarView.entries.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = view == option,
                    onClick = { view = option },
                    shape = SegmentedButtonDefaults.itemShape(index, CalendarView.entries.size, RoundedCornerShape(8.dp)),
                    icon = {},
                ) { Text(option.label) }
            }
        }
        Section(
            when (view) {
                CalendarView.DAY -> date.format(DayHeading)
                CalendarView.WEEK -> "${from.format(ShortDay)} a ${to.format(ShortDay)}"
                CalendarView.MONTH -> date.format(MonthHeading)
            }.replaceFirstChar { it.titlecase(PtBr) },
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(onClick = { move(-1) }) { Text("Anterior") }
            TextButton(onClick = { anchor = today.toString() }) { Text("Hoje") }
            TextButton(onClick = { move(1) }) { Text("Próximo") }
        }

        val entries = ledger.calendar(from, to, today, payday)
        if (entries.isEmpty()) Muted("Nada marcado neste período.")
        entries.groupBy { it.date }.forEach { (day, items) ->
            if (view != CalendarView.DAY) Section(day.format(DayHeading).replaceFirstChar { it.titlecase(PtBr) })
            items.forEach { entry ->
                val target = when {
                    entry.cardId != null -> "invoices/${entry.cardId}"
                    entry.commitmentId != null && !entry.done -> "pay/${entry.commitmentId}@${entry.month}"
                    entry.commitmentId != null -> "commitment/${entry.commitmentId}"
                    entry.receivableId != null -> "receivable/${entry.receivableId}"
                    entry.kind == CalendarKind.SUBSCRIPTION -> "recurrences/0"
                    else -> null
                }
                ListRow(
                    title = entry.title,
                    subtitle = entry.describe(today),
                    value = entry.amount?.format(),
                    onClick = target?.let { route -> { navigator.open(route) } },
                )
            }
        }
    }
}
