package br.com.assistentefinanceiro.domain.billing

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.Horizon
import br.com.assistentefinanceiro.domain.planning.PlanningOptions
import br.com.assistentefinanceiro.domain.planning.freeBalance
import br.com.assistentefinanceiro.domain.planning.likelyPaid
import br.com.assistentefinanceiro.domain.planning.pendingOccurrences
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

private val december = YearMonth.of(2026, 12)

private val power = Commitment(
    id = 1, description = "Luz", amount = Money(10_000), firstDue = day(12, 20), monthly = true, estimated = true,
)

private fun slip(
    cents: Long = 11_000,
    due: LocalDate = day(12, 22),
    barcode: String = "1".repeat(44),
    month: YearMonth = december,
) = BillSlip(commitmentId = 1, month = month, barcode = barcode, amount = Money(cents), due = due)

private fun book(vararg slips: BillSlip) = ledger().copy(commitments = listOf(power), slips = slips.toList())

private fun Ledger.status(on: LocalDate = today) =
    statusOf(pendingOccurrences(day(12, 31)).single(), on)

private fun capture(cents: Long, date: LocalDate, type: TransactionType = TransactionType.EXPENSE) = CaptureRecord(
    id = 7, institutionId = "inter", receivedAt = 0, postedWhen = 0, date = date, text = "",
    amount = Money(cents), suggestedType = type, onCard = false,
)

/** Hoje é 15/12/2026. */
class BillTest {
    @Test
    fun `a boleto replaces the forecast of its own month only`() {
        val (first, second) = book(slip()).pendingOccurrences(day(1, 31, 2027))

        assertEquals(Money(11_000), first.amount)
        assertEquals(day(12, 22), first.due)
        assertEquals(december, first.month)
        assertFalse(first.estimated)
        assertEquals(Money(10_000), second.amount)
        assertTrue(second.estimated)
    }

    @Test
    fun `the free balance counts the boleto once and is no longer an estimate`() {
        val free = book(slip()).freeBalance(today, PlanningOptions(horizon = Horizon.END_OF_MONTH))

        assertEquals(Money(11_000), free.commitments)
        assertFalse(free.estimated)
    }

    @Test
    fun `a boleto due before the forecast date is already listed`() {
        assertEquals(1, book(slip(due = day(12, 16))).pendingOccurrences(day(12, 17)).size)
        assertEquals(0, book(slip(due = day(12, 28))).pendingOccurrences(day(12, 21)).size)
    }

    @Test
    fun `a cancelled or settled boleto is no longer pending`() {
        assertTrue(book(slip().copy(cancelled = true)).pendingOccurrences(day(12, 31)).isEmpty())
        val settled = book(slip()).copy(settlements = listOf(Settlement(1, december)))
        assertTrue(settled.pendingOccurrences(day(12, 31)).isEmpty())
    }

    @Test
    fun `the status follows the dates until there is evidence of payment`() {
        assertEquals(BillStatus.PENDING, book(slip()).status())
        assertEquals(BillStatus.DUE_SOON, book(slip(due = day(12, 18))).status())
        assertEquals(BillStatus.DUE_SOON, book(slip(due = today)).status())
        assertEquals(BillStatus.OVERDUE, book(slip(due = day(12, 14))).status())
    }

    @Test
    fun `sending it to the bank only leaves the payment under verification`() {
        val sent = book(slip(due = day(12, 14)).copy(sentOn = today))

        assertEquals(BillStatus.CHECKING, sent.status())
        assertEquals(1, sent.pendingOccurrences(day(12, 31)).size)
    }

    @Test
    fun `a matching expense or a pending notification makes it probably paid`() {
        val recorded = book(slip()).copy(transactions = listOf(expense(id = 1, cents = 11_000, date = today)))
        val notified = book(slip()).copy(captures = listOf(capture(11_000, today)))

        assertEquals(BillStatus.LIKELY_PAID, recorded.status(day(12, 20)))
        assertEquals(BillStatus.LIKELY_PAID, notified.status(day(12, 20)))
        assertEquals(1, notified.likelyPaid(day(12, 31)).size)
        assertEquals(BillStatus.PENDING, book(slip()).copy(captures = listOf(capture(10_999, today))).status())
        val income = capture(11_000, today, TransactionType.INCOME)
        assertEquals(BillStatus.PENDING, book(slip()).copy(captures = listOf(income)).status())
    }

    @Test
    fun `a payment made well before the due date is found by the day it was sent to the bank`() {
        val early = book(slip(due = day(1, 8, 2027)).copy(sentOn = today))
            .copy(transactions = listOf(expense(id = 1, cents = 11_000, date = today)))

        assertEquals(BillStatus.LIKELY_PAID, statusOf(early, today))
    }

    private fun statusOf(book: Ledger, on: LocalDate) =
        book.statusOf(book.pendingOccurrences(day(1, 10, 2027)).first(), on)

    @Test
    fun `a boleto is refused when repeated, settled or out of range`() {
        val book = book(slip())

        assertEquals(listOf(BillError.DUPLICATE), book.validateSlip(slip(month = YearMonth.of(2027, 1)), power))
        assertEquals(listOf(BillError.TAKEN), book.validateSlip(slip(barcode = "2".repeat(44)), power))
        assertEquals(listOf(BillError.AMOUNT), ledger().validateSlip(slip(cents = 0), power))
        assertEquals(listOf(BillError.PAYEE), ledger().validateSlip(slip(), power.copy(description = " ")))
        val settled = book().copy(settlements = listOf(Settlement(1, december)))
        assertEquals(listOf(BillError.SETTLED), settled.validateSlip(slip(), power))
    }

    @Test
    fun `offers the forecast accounts a new boleto may belong to`() {
        val book = book()

        assertEquals(listOf(power), book.similarTo(Money(11_500), day(12, 23)).map { it.commitment })
        assertTrue(book.similarTo(Money(11_000), day(3, 1, 2027)).none { it.month == december })
        assertTrue(book(slip()).similarTo(Money(11_000), day(12, 22)).isEmpty())
    }
}
