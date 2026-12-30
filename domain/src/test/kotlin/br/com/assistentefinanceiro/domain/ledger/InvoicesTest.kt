package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.nubankCard
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun purchase(cents: Long, date: LocalDate = today, installments: Int = 1, paid: Int = 0) =
    expense(cents = cents, date = date, accountId = null, cardId = 1)
        .copy(installments = installments, paidInstallments = paid)

private fun payment(cents: Long, date: LocalDate = today, invoice: YearMonth? = null) = Transaction(
    type = TransactionType.CARD_PAYMENT,
    amount = Money(cents),
    date = date,
    description = "",
    accountId = 1,
    cardId = 1,
    invoice = invoice,
)

private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

private fun month(month: Int, year: Int = 2026) = YearMonth.of(year, month)

/** Cartão de teste: fecha dia 25, vence dia 5 do mês seguinte. */
class InvoicesTest {
    @Test
    fun `a purchase on the closing day belongs to the next invoice`() {
        assertEquals(month(12), nubankCard.invoiceMonthOf(day(12, 24)))
        assertEquals(month(1, 2027), nubankCard.invoiceMonthOf(day(12, 25)))
    }

    @Test
    fun `due date is in the following month when it comes before the closing day`() {
        assertEquals(day(1, 5, 2027), nubankCard.dueDateOf(month(12)))
        assertEquals(day(12, 20), nubankCard.copy(closingDay = 10, dueDay = 20).dueDateOf(month(12)))
    }

    @Test
    fun `short months clamp the closing and due days`() {
        val card = nubankCard.copy(closingDay = 31, dueDay = 30)

        assertEquals(day(2, 28), card.closingDateIn(month(2)))
        assertEquals(day(3, 30), card.dueDateOf(month(2)))
    }

    @Test
    fun `installments go to consecutive invoices and add up to the total`() {
        val invoices = ledger(purchase(10_000, installments = 3)).invoicesOf(1, today)

        assertEquals(listOf(month(12), month(1, 2027), month(2, 2027)), invoices.map { it.month })
        assertEquals(listOf(Money(3_334), Money(3_333), Money(3_333)), invoices.map { it.total })
    }

    @Test
    fun `installments paid before the purchase was recorded do not come back as debt`() {
        val book = ledger(purchase(30_000, date = day(10, 1), installments = 3, paid = 2))

        assertEquals(listOf(month(12) to Money(10_000)), book.invoicesOf(1, today).map { it.month to it.remaining })
        assertEquals(Money(10_000), book.outstandingOf(1, today))
    }

    @Test
    fun `payments settle the oldest invoice first`() {
        val book = ledger(purchase(5_000, date = day(11, 1)), purchase(7_000), payment(6_000, invoice = month(12)))

        assertEquals(listOf(Money(0), Money(6_000)), book.invoicesOf(1, today).map { it.remaining })
    }

    @Test
    fun `a payment scheduled for later has not happened yet`() {
        val book = ledger(purchase(5_000), payment(5_000, date = day(12, 20)))

        assertEquals(Money(5_000), book.invoicesOf(1, today).single().remaining)
    }

    @Test
    fun `a refund reduces the invoice and any excess credits the next one`() {
        val refund = purchase(8_000, date = day(11, 1)).copy(type = TransactionType.REFUND)
        val book = ledger(purchase(5_000, date = day(11, 1)), refund, purchase(7_000))

        assertEquals(listOf(month(12) to Money(4_000)), book.invoicesOf(1, today).map { it.month to it.remaining })
    }

    @Test
    fun `installments only exist on card purchases and stay within bounds`() {
        val book = ledger()
        val onAccount = expense().copy(installments = 2)

        assertEquals(listOf(TransactionError.INSTALLMENTS), book.validate(onAccount))
        assertEquals(listOf(TransactionError.INSTALLMENTS), book.validate(purchase(1_000, installments = 73)))
        assertEquals(listOf(TransactionError.INSTALLMENTS), book.validate(purchase(1_000, installments = 2, paid = 2)))
        assertEquals(emptyList<TransactionError>(), book.validate(purchase(1_000, installments = 12, paid = 11)))
    }

    @Test
    fun `a payment without a chosen invoice never touches one that had not closed`() {
        // Pagamento da fatura anterior, cujas compras o app nunca viu.
        val book = ledger(purchase(50_000), payment(80_000))

        assertEquals(Money(50_000), book.invoicesOf(1, today).single().remaining)
        assertEquals(Money(50_000), book.outstandingOf(1, today))
    }

    @Test
    fun `a payment for the open invoice anticipates it`() {
        val book = ledger(purchase(5_000), payment(9_000, invoice = month(12)))

        assertEquals(Money(0), book.invoicesOf(1, today).single().remaining)
        assertEquals(Money(0), book.outstandingOf(1, today))
    }

    @Test
    fun `a refund dated later does not count yet`() {
        val refund = purchase(5_000, date = day(12, 20)).copy(type = TransactionType.REFUND)
        val book = ledger(purchase(5_000), refund)

        assertEquals(Money(5_000), book.invoicesOf(1, today).single().remaining)
    }

    @Test
    fun `a refund credits later invoices and never an earlier one`() {
        val refund = purchase(5_000).copy(type = TransactionType.REFUND)
        val book = ledger(purchase(5_000, date = day(11, 1)), refund)

        assertEquals(listOf(month(11) to Money(5_000)), book.invoicesOf(1, today).map { it.month to it.remaining })
    }

    @Test
    fun `suggests the closed invoice while it is payable and the open one afterwards`() {
        val empty = ledger()

        // Até o vencimento de novembro (05/12), um pagamento é dela mesmo sem compras registradas.
        assertEquals(month(11), empty.suggestedInvoice(nubankCard, day(12, 3)))
        assertEquals(month(12), empty.suggestedInvoice(nubankCard, today))
        // Atrasada: continua sendo ela.
        assertEquals(month(11), ledger(purchase(5_000, date = day(11, 1))).suggestedInvoice(nubankCard, today))
    }

    @Test
    fun `the payment draft covers closed invoices first and otherwise the open one`() {
        val both = ledger(purchase(5_000, date = day(11, 1)), purchase(7_000)).paymentDraft(nubankCard, today)
        val openOnly = ledger(purchase(7_000)).paymentDraft(nubankCard, today)

        assertEquals(Money(5_000) to month(11), both.amount to both.invoice)
        assertEquals(Money(7_000) to month(12), openOnly.amount to openOnly.invoice)
    }

    @Test
    fun `tells whether an invoice is paid, overdue, closed, open or future`() {
        val book = ledger(purchase(6_000, date = day(11, 1)), purchase(9_000, installments = 3))
        val status = book.invoicesOf(1, today).map { it.status(nubankCard, today) }

        assertEquals(
            listOf(InvoiceStatus.OVERDUE, InvoiceStatus.OPEN, InvoiceStatus.FUTURE, InvoiceStatus.FUTURE),
            status,
        )
    }
}
