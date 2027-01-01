package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.ledger.closingDateIn
import br.com.assistentefinanceiro.domain.ledger.invoicesOf
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

enum class CalendarKind(val label: String) {
    PAYABLE("Conta a pagar"),
    BOLETO("Boleto"),
    RECEIVABLE("Recebimento"),
    PAYDAY("Salário"),
    INVOICE("Vencimento da fatura"),
    CLOSING("Fechamento da fatura"),
    SCHEDULED("Agendado"),
    SUBSCRIPTION("Assinatura no cartão"),
}

data class CalendarEntry(
    val date: LocalDate,
    val kind: CalendarKind,
    val title: String,
    val amount: Money?,
    val estimated: Boolean = false,
    /** Já pago ou recebido. */
    val done: Boolean = false,
    val incoming: Boolean = false,
    val commitmentId: Long? = null,
    val month: YearMonth? = null,
    val cardId: Long? = null,
    val receivableId: Long? = null,
)

private fun months(from: LocalDate, to: LocalDate) =
    generateSequence(YearMonth.from(from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(to) }.toList()

/**
 * Tudo o que tem data entre [from] e [to]. Parcelas não aparecem sozinhas: já estão na fatura. A
 * assinatura no cartão é só um aviso, porque o valor também entra na fatura.
 */
fun Ledger.calendar(from: LocalDate, to: LocalDate, today: LocalDate, payday: Int?): List<CalendarEntry> {
    fun inRange(date: LocalDate) = date in from..to

    // O lançamento que paga uma conta já aparece nela; com data futura, ela ainda não está paga.
    // Dívida sem prazo não está no calendário: o dinheiro agendado aparece como lançamento.
    val dated = receivables.filter { it.due != null && !it.writtenOff }.map { it.id }.toSet()
    val linked = settlements.mapNotNull { it.transactionId }.toSet() +
        receivablePayments.filter { it.receivableId in dated }.mapNotNull { it.transactionId }
    val upcoming = transactions.filter { it.date > today }.map { it.id }.toSet()
    fun paid(occurrence: Occurrence) = settlements.any {
        it.commitmentId == occurrence.commitment.id && it.month == occurrence.month &&
            it.transactionId !in upcoming
    }

    val accountsDue = occurrences(to).filter { inRange(it.due) }.map {
        val incoming = it.commitment.kind == CommitmentKind.RECEIVABLE
        val kind = when {
            incoming -> CalendarKind.RECEIVABLE
            it.slip != null -> CalendarKind.BOLETO
            else -> CalendarKind.PAYABLE
        }
        CalendarEntry(
            date = it.due, kind = kind, title = it.commitment.description, amount = it.amount,
            estimated = it.estimated, done = paid(it), incoming = incoming,
            commitmentId = it.commitment.id, month = it.month,
        )
    }

    val invoices = cards.flatMap { card ->
        invoicesOf(card.id, today).flatMap { invoice ->
            listOfNotNull(
                CalendarEntry(
                    date = invoice.due, kind = CalendarKind.INVOICE, title = "Fatura ${card.name}",
                    amount = invoice.total, done = invoice.remaining == Money(0),
                    month = invoice.month, cardId = card.id,
                ).takeIf { inRange(invoice.due) },
                CalendarEntry(
                    date = card.closingDateIn(invoice.month), kind = CalendarKind.CLOSING,
                    title = "Fatura ${card.name}", amount = null, done = invoice.closing <= today,
                    month = invoice.month, cardId = card.id,
                ).takeIf { inRange(invoice.closing) },
            )
        }
    }

    val paydays = if (payday == null) {
        emptyList()
    } else {
        months(from, to)
            .map { it.atDay(minOf(payday, it.lengthOfMonth())) }
            .filter(::inRange)
            .map { CalendarEntry(it, CalendarKind.PAYDAY, "Salário", amount = null, incoming = true) }
    }

    // Compra no cartão está na fatura; pagamento de fatura, no vencimento dela.
    val scheduled = transactions
        .filter { it.date > today && inRange(it.date) && it.cardId == null && it.id !in linked }
        .map {
            CalendarEntry(
                date = it.date, kind = CalendarKind.SCHEDULED, title = it.description.ifBlank { it.type.label },
                amount = it.amount, incoming = it.type == TransactionType.INCOME,
            )
        }

    val charges = recurrences(today)
        .filter { it.onCard && it.status == SubscriptionStatus.ACTIVE }
        .flatMap { found ->
            val next = found.next ?: return@flatMap emptyList()
            generateSequence(0L) { it + 1 }
                .map { next.plusMonths(it) }
                .takeWhile { it <= to }
                .filter(::inRange)
                .map { CalendarEntry(it, CalendarKind.SUBSCRIPTION, found.name, found.monthly, estimated = true) }
                .toList()
        }

    val debts = receivables.filter { !it.writtenOff && it.due != null && inRange(it.due) }.map {
        // Pagamento com data futura ainda não entrou.
        val ahead = receivablePayments.filter { p -> p.receivableId == it.id && p.transactionId in upcoming }
        val left = outstanding(it) + Money(ahead.sumOf { p -> valueOf(p).cents })
        val done = left == Money(0)
        CalendarEntry(
            it.due!!, CalendarKind.RECEIVABLE, it.person, if (done) it.amount else left,
            done = done, incoming = true, receivableId = it.id,
        )
    }

    return (accountsDue + invoices + paydays + scheduled + charges + debts)
        .sortedWith(compareBy<CalendarEntry> { it.date }.thenBy { it.kind.ordinal })
}

/** Um aviso local. Não leva valores: a notificação pode aparecer na tela bloqueada. */
data class Reminder(val key: String, val date: LocalDate, val title: String, val text: String)

private val DayMonth = DateTimeFormatter.ofPattern("dd/MM")

private fun dueText(due: LocalDate, today: LocalDate) = when {
    due < today -> "Vencido em ${due.format(DayMonth)}"
    // Texto próprio no dia: o aviso volta a aparecer.
    due == today -> "Vence hoje, ${due.format(DayMonth)}"
    else -> "Vence em ${due.format(DayMonth)}"
}

private fun Ledger.billReminder(occurrence: Occurrence, key: String, text: String): Reminder {
    val paid = paymentCandidates(occurrence).isNotEmpty() || capturedPayment(occurrence) != null
    val hint = if (paid) ". Parece pago: confirme no app." else ""
    return Reminder(key, occurrence.due, occurrence.commitment.description, text + hint)
}

/** O que está vencido ou vence (ou fecha) em até [daysBefore] dias. */
fun Ledger.reminders(today: LocalDate, daysBefore: Int): List<Reminder> {
    val limit = today.plusDays(daysBefore.toLong())
    val bills = pendingOccurrences(limit)
        .filter { it.commitment.kind == CommitmentKind.PAYABLE }
        .groupBy { it.commitment.id }
        .flatMap { (id, own) ->
            val (overdue, ahead) = own.partition { it.due < today }
            // Meses acumulados viram um aviso só.
            val late = if (overdue.size > 1) {
                val first = overdue.first()
                val text = "${overdue.size} vencidos desde ${first.due.format(DayMonth)}"
                listOf(billReminder(first, "bill:$id:overdue", text))
            } else {
                overdue.map { billReminder(it, "bill:$id:${it.month}", dueText(it.due, today)) }
            }
            late + ahead.map { billReminder(it, "bill:$id:${it.month}", dueText(it.due, today)) }
        }
    val invoices = cards.flatMap { card ->
        invoicesOf(card.id, today).flatMap { invoice ->
            val title = "Fatura ${card.name}"
            listOfNotNull(
                Reminder("invoice:${card.id}:${invoice.month}", invoice.due, title, dueText(invoice.due, today))
                    .takeIf { invoice.remaining > Money(0) && invoice.due <= limit },
                Reminder(
                    "closing:${card.id}:${invoice.month}", invoice.closing, title,
                    "Fecha em ${invoice.closing.format(DayMonth)}",
                ).takeIf { invoice.closing in today..limit },
            )
        }
    }
    val month = YearMonth.from(today)
    val spending = budgetUsage(month, today).filter { it.status != BudgetStatus.WITHIN }.map {
        val name = if (it.categoryId == null) "Orçamento geral" else "Orçamento de ${budgetName(it.categoryId)}"
        Reminder("budget:${it.categoryId ?: 0}:$month", today, name, it.status.label.replaceFirstChar(Char::uppercase))
    }
    return (bills + invoices + spending).sortedBy { it.date }
}
