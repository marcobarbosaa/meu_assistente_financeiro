package br.com.assistentefinanceiro.domain.billing

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.model.Subscription
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.CalendarKind
import br.com.assistentefinanceiro.domain.planning.asCommitment
import br.com.assistentefinanceiro.domain.planning.calendar
import br.com.assistentefinanceiro.domain.planning.pendingOccurrences
import br.com.assistentefinanceiro.domain.planning.recurrences
import br.com.assistentefinanceiro.domain.planning.reminders
import br.com.assistentefinanceiro.domain.planning.similarAccount
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

private val december = YearMonth.of(2026, 12)

private val condo = Commitment(1, description = "Condomínio", amount = Money(80_000), firstDue = day(12, 20), monthly = true)

private fun slip(cents: Long = 82_350, due: LocalDate = day(12, 22), month: YearMonth = december) =
    BillSlip(1, month, "1".repeat(44), Money(cents), due)

private fun book() = ledger().copy(commitments = listOf(condo))

private fun charge(id: Long, month: Int, dayOfMonth: Int = 3, text: String = "Streaming", card: Long? = 1) = expense(
    id = id, cents = 3_990, date = day(month, dayOfMonth), description = text,
    accountId = if (card == null) 1 else null, cardId = card,
)

/** Casos apontados pela revisão. Hoje é 15/12/2026. */
class BillReviewTest {
    @Test
    fun `any nearby forecast account is offered, the closest value first`() {
        val rent = Commitment(2, description = "Aluguel", amount = Money(200_000), firstDue = day(12, 22))
        val both = book().copy(commitments = listOf(rent, condo))

        assertEquals(listOf("Condomínio", "Aluguel"), both.similarTo(Money(82_350), day(12, 22)).map { it.commitment.description })
        assertTrue(book().similarTo(Money(80_000), day(2, 22, 2027)).none { it.month == december })
    }

    @Test
    fun `warns about a similar account already paid around that date`() {
        val paid = book().copy(settlements = listOf(Settlement(1, december)))

        assertEquals(listOf("Condomínio"), paid.paidSimilarTo(Money(82_350), day(12, 22)).map { it.commitment.description })
        assertTrue(book().paidSimilarTo(Money(82_350), day(12, 22)).isEmpty())
    }

    @Test
    fun `a boleto that looks like a card invoice is pointed out`() {
        val purchase = expense(id = 1, cents = 30_000, date = day(11, 10), accountId = null, cardId = 1)

        assertNotNull(ledger(purchase).invoiceLike(Money(30_000), day(12, 6), today))
        assertEquals(null, ledger(purchase).invoiceLike(Money(30_000), day(12, 20), today))
        assertEquals(null, ledger(purchase).invoiceLike(Money(29_000), day(12, 5), today))
    }

    @Test
    fun `verification expires, so an unpaid boleto shows as overdue again`() {
        val book = book().copy(slips = listOf(slip(due = day(12, 12)).copy(sentOn = day(12, 10))))

        assertEquals(BillStatus.OVERDUE, book.statusOf(book.pendingOccurrences(today).first(), today))
    }

    @Test
    fun `a boleto left outside the schedule by an edit is still owed`() {
        val moved = book().copy(
            commitments = listOf(condo.copy(firstDue = day(4, 20, 2027))),
            slips = listOf(slip()),
        )

        assertEquals(listOf(Money(82_350)), moved.pendingOccurrences(day(12, 31)).map { it.amount })
    }

    @Test
    fun `a payment dated ahead is neither done nor listed twice`() {
        val payment = expense(id = 1, cents = 80_000, date = day(12, 20), description = "Condomínio")
        val book = ledger(payment).copy(
            commitments = listOf(condo), settlements = listOf(Settlement(1, december, 1)),
        )

        val entry = book.calendar(day(12, 1), day(12, 31), today, null).single()

        assertEquals(CalendarKind.PAYABLE, entry.kind)
        assertFalse(entry.done)
    }

    @Test
    fun `only confirmed card subscriptions are on the calendar, every month of the range`() {
        val charges = ledger(charge(1, 10), charge(2, 11), charge(3, 12))
        val confirmed = charges.copy(
            subscriptions = listOf(Subscription("streaming", "Streaming", SubscriptionStatus.ACTIVE)),
        )
        fun dates(book: br.com.assistentefinanceiro.domain.model.Ledger) = book
            .calendar(day(1, 1, 2027), day(2, 28, 2027), today, null)
            .filter { it.kind == CalendarKind.SUBSCRIPTION }.map { it.date }

        assertTrue(dates(charges).isEmpty())
        assertEquals(listOf(day(1, 3, 2027), day(2, 3, 2027)), dates(confirmed))
    }

    @Test
    fun `a late charge is still expected this month`() {
        val late = ledger(charge(1, 9, 8, card = null), charge(2, 10, 8, card = null), charge(3, 11, 8, card = null))

        assertEquals(day(12, 8), late.recurrences(today).single().next)
    }

    @Test
    fun `points at a forecast account that may be the same charge`() {
        val debit = ledger(
            charge(1, 10, text = "VIVO FIBRA", card = null), charge(2, 11, text = "VIVO FIBRA", card = null),
            charge(3, 12, text = "VIVO FIBRA", card = null),
        ).copy(commitments = listOf(Commitment(9, description = "Internet", amount = Money(3_990), firstDue = day(1, 4), monthly = true)))
        val found = debit.recurrences(today).single()

        assertEquals("Internet", debit.similarAccount(found, today)?.description)
        assertNotNull(debit.asCommitment(found))
    }

    @Test
    fun `reminds again on the due day and sums up old months in one notice`() {
        val book = book().copy(commitments = listOf(condo.copy(firstDue = day(9, 15))))

        val reminders = book.reminders(today, daysBefore = 3)

        assertEquals(listOf("3 vencidos desde 15/09", "Vence hoje, 15/12"), reminders.map { it.text })
        assertEquals("bill:1:overdue", reminders.first().key)
    }
}
