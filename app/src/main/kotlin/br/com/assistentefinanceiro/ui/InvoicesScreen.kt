package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.domain.ledger.Invoice
import br.com.assistentefinanceiro.domain.ledger.invoicesOf
import br.com.assistentefinanceiro.domain.ledger.outstandingOf
import br.com.assistentefinanceiro.domain.ledger.status
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val InvoiceMonth = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PtBr)
private const val PAID_SHOWN = 3

fun invoiceName(month: YearMonth): String = month.format(InvoiceMonth).replaceFirstChar { it.titlecase(PtBr) }

@Composable
fun InvoicesScreen(card: Card, ledger: Ledger, navigator: Navigator) {
    val today = LocalDate.now()
    val (paid, pending) = ledger.invoicesOf(card.id, today).partition { it.remaining == Money(0) }

    Screen(
        title = card.name,
        onBack = navigator.back,
        action = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SecondaryButton("Editar cartão", { navigator.open("card/${card.id}") })
                PrimaryButton("Pagar fatura", { navigator.open("paycard/${card.id}") })
            }
        },
    ) {
        AmountLine("Em aberto no cartão", ledger.outstandingOf(card.id, today), emphasis = true)
        if (pending.isEmpty()) Muted("Nenhuma fatura em aberto.")
        pending.forEach { InvoiceRow(it, card, today) }
        if (paid.isNotEmpty()) {
            Section("Pagas")
            paid.takeLast(PAID_SHOWN).reversed().forEach { InvoiceRow(it, card, today) }
        }
        Muted("Valores calculados pelos lançamentos registrados. Confira com a fatura do banco.")
    }
}

@Composable
private fun InvoiceRow(invoice: Invoice, card: Card, today: LocalDate) {
    val partial = if (invoice.paid > Money(0) && invoice.remaining > Money(0)) {
        ", pago ${invoice.paid.format()}"
    } else {
        ""
    }
    ListRow(
        title = invoiceName(invoice.month),
        subtitle = "Vence ${invoice.due.format(ShortDay)}, ${invoice.status(card, today).label}$partial",
        value = if (invoice.remaining == Money(0)) invoice.total.format() else invoice.remaining.format(),
    )
}
