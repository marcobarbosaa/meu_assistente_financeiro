package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.FreeBalance
import br.com.assistentefinanceiro.domain.planning.Horizon
import br.com.assistentefinanceiro.domain.planning.dailyLimit
import br.com.assistentefinanceiro.domain.planning.freeBalance
import br.com.assistentefinanceiro.domain.planning.likelyPaid
import br.com.assistentefinanceiro.planning.PlanningSettings
import java.time.LocalDate
import java.time.format.DateTimeFormatter

val ShortDay: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM")

/** A "conta aberta": o saldo livre sempre aparece como resultado da subtração. */
@Composable
fun FreeBalanceSection(ledger: Ledger, today: LocalDate, navigator: Navigator) {
    val context = LocalContext.current
    val options = remember { PlanningSettings(context).load() }
    val free = ledger.freeBalance(today, options)
    val negative = free.free < Money(0)

    Muted("Saldo livre estimado até ${free.end.format(ShortDay)}")
    Text(
        free.free.format(),
        style = MaterialTheme.typography.displayMedium,
        color = if (negative) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
    CompositionBar(free)

    AmountLine("Saldo nas contas", free.balance)
    Subtraction("Faturas do cartão", free.invoices)
    Subtraction(if (free.estimated) "Contas a pagar (estimado)" else "Contas a pagar", free.commitments)
    Subtraction("Lançamentos agendados", free.scheduled)
    Subtraction("Reservado para metas", free.reserved)
    if (free.receivables > Money(0)) {
        val label = if (free.receivablesEstimated) "Recebimentos previstos (estimado)" else "Recebimentos previstos"
        AmountLine(label, free.receivables)
    }
    // Traço duplo separa o resultado.
    HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outline)
    HorizontalDivider(Modifier.padding(top = 2.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.outline)
    AmountLine("Livre", free.free, emphasis = true)
    if (free.laterInstallments > Money(0)) {
        // Espaço inseparável: o valor não se parte entre "R$" e o número.
        Muted("Parcelas em faturas futuras, fora desta conta: ${free.laterInstallments.format().replace(' ', '\u00A0')}")
    }

    val likely = ledger.likelyPaid(free.end)
    if (likely.isNotEmpty()) {
        ListRow(
            title = if (likely.size == 1) "Uma conta parece já paga" else "${likely.size} contas parecem já pagas",
            subtitle = "Confirme para não descontar duas vezes",
            onClick = { navigator.open("planning") },
        )
    }

    val limit = ledger.dailyLimit(today, free)
    Section("Por dia")
    AmountLine(if (limit.days == 1) "Só hoje" else "Nos próximos ${limit.days} dias", limit.perDay)
    AmountLine("Gasto hoje", limit.spentToday)
    if (limit.left < Money(0)) {
        AmountLine("Acima do limite de hoje", -limit.left, emphasis = true)
    } else {
        AmountLine("Ainda dá para gastar hoje", limit.left, emphasis = true)
    }

    if (options.horizon == Horizon.NEXT_PAYDAY && options.payday == null) {
        ListRow(
            title = "Informe o dia do seu salário",
            subtitle = "Até lá, o período vai até o fim do mês",
            onClick = { navigator.open("planning") },
        )
    }
}

@Composable
private fun Subtraction(label: String, value: Money) {
    if (value > Money(0)) AmountLine(label, -value)
}

/** Quanto do saldo está comprometido e quanto está livre. */
@Composable
private fun CompositionBar(free: FreeBalance) {
    if (free.balance <= Money(0)) return
    val available = free.free.cents.coerceIn(0, free.balance.cents)
    val share = available.toFloat() / free.balance.cents
    val description = "${(share * 100).toInt()}% do saldo está livre"
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.outlineVariant)
            .semantics { contentDescription = description },
    ) {
        if (share > 0f) Box(Modifier.fillMaxWidth(share).height(8.dp).background(MaterialTheme.colorScheme.primary))
    }
}
