package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth

private fun YearMonth.day(day: Int): LocalDate = atDay(minOf(day, lengthOfMonth()))

fun Card.closingDateIn(month: YearMonth): LocalDate = month.day(closingDay)

/** Fatura identificada pelo mês em que fecha. No dia do fechamento a compra já é da seguinte. */
fun Card.invoiceMonthOf(date: LocalDate): YearMonth {
    val month = YearMonth.from(date)
    return if (date < closingDateIn(month)) month else month.plusMonths(1)
}

fun Card.dueDateOf(month: YearMonth): LocalDate =
    if (dueDay > closingDay) month.day(dueDay) else month.plusMonths(1).day(dueDay)

data class Invoice(
    val cardId: Long,
    val month: YearMonth,
    val closing: LocalDate,
    val due: LocalDate,
    val total: Money,
    val paid: Money,
) {
    val remaining: Money get() = total - paid
}

enum class InvoiceStatus(val label: String) {
    PAID("paga"),
    OVERDUE("atrasada"),
    CLOSED("fechada"),
    OPEN("aberta"),
    FUTURE("futura"),
}

fun Invoice.status(card: Card, today: LocalDate) = when {
    remaining == Money(0) -> InvoiceStatus.PAID
    due < today -> InvoiceStatus.OVERDUE
    closing <= today -> InvoiceStatus.CLOSED
    month == card.invoiceMonthOf(today) -> InvoiceStatus.OPEN
    else -> InvoiceStatus.FUTURE
}

/** A fatura fechada mais recente em [date]. */
fun Card.lastClosedAt(date: LocalDate): YearMonth = invoiceMonthOf(date).minusMonths(1)

/** Valor de cada parcela; uma compra à vista é uma parcela só. */
fun Transaction.installmentAmounts(): List<Money> = amount.split(installments.coerceAtLeast(1))

/**
 * Faturas do cartão, da mais antiga à mais nova.
 *
 * Um pagamento quita, da mais antiga em diante, só até a fatura que ele indica. O que sobrar é
 * ignorado: costuma ser compra que o app nunca viu, e não pode abater gasto registrado.
 * Estorno maior que a própria fatura vira crédito para as seguintes.
 */
fun Ledger.invoicesOf(cardId: Long, today: LocalDate): List<Invoice> {
    val card = cards.firstOrNull { it.id == cardId } ?: return emptyList()
    val own = transactions.filter { it.cardId == cardId }

    val net = sortedMapOf<YearMonth, Long>()
    own.forEach { item ->
        val month = card.invoiceMonthOf(item.date)
        if (item.type == TransactionType.EXPENSE) {
            item.installmentAmounts().forEachIndexed { index, part ->
                if (index >= item.paidInstallments) {
                    net.merge(month.plusMonths(index.toLong()), part.cents, Math::addExact)
                }
            }
        } else if (item.type == TransactionType.REFUND && item.date <= today) {
            net.merge(month, -item.amount.cents, Math::addExact)
        }
    }

    var credit = 0L
    val charges = net.mapValues { (_, value) ->
        val balance = Math.addExact(value, credit)
        credit = minOf(0, balance)
        maxOf(0, balance)
    }

    val paid = mutableMapOf<YearMonth, Long>()
    own.filter { it.type == TransactionType.CARD_PAYMENT && it.date <= today }
        .sortedWith(compareBy<Transaction> { it.date }.thenBy { it.id })
        .forEach { payment ->
            val target = payment.invoice ?: card.lastClosedAt(payment.date)
            var left = payment.amount.cents
            charges.forEach { (month, charge) ->
                if (month <= target) {
                    val used = minOf(left, charge - (paid[month] ?: 0))
                    paid[month] = (paid[month] ?: 0) + used
                    left -= used
                }
            }
        }

    return charges.filterValues { it > 0 }.map { (month, total) ->
        Invoice(cardId, month, card.closingDateIn(month), card.dueDateOf(month), Money(total), Money(paid[month] ?: 0))
    }
}

/**
 * A fatura que um pagamento feito em [date] quita, se o usuário não disser outra. Até o vencimento
 * de uma fatura sem compras registradas, o pagamento é dela, não da que está aberta.
 */
fun Ledger.suggestedInvoice(card: Card, date: LocalDate): YearMonth {
    val last = card.lastClosedAt(date)
    val invoices = invoicesOf(card.id, date)
    val owed = invoices.any { it.month <= last && it.remaining > Money(0) }
    val unseen = date <= card.dueDateOf(last) && invoices.none { it.month == last }
    return if (owed || unseen) last else card.invoiceMonthOf(date)
}

/** O pagamento sugerido; a conta só vem preenchida quando é única. */
fun Ledger.paymentDraft(card: Card, today: LocalDate): Transaction {
    val target = suggestedInvoice(card, today)
    val amount = invoicesOf(card.id, today)
        .filter { it.month <= target }
        .fold(Money(0)) { sum, invoice -> sum + invoice.remaining }
    return Transaction(
        type = TransactionType.CARD_PAYMENT,
        amount = amount,
        date = today,
        description = "",
        accountId = accounts.singleOrNull()?.id,
        cardId = card.id,
        invoice = target,
    )
}
