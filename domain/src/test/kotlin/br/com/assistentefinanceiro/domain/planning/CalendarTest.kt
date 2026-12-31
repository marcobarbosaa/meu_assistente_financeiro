package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

private val rent = Commitment(id = 1, description = "Aluguel", amount = Money(50_000), firstDue = day(12, 10))
private val net = Commitment(id = 2, description = "Internet", amount = Money(10_000), firstDue = day(12, 18), monthly = true)
private val fee = Commitment(
    id = 3, kind = CommitmentKind.RECEIVABLE, description = "Aula", amount = Money(20_000), firstDue = day(12, 22),
)
private val netSlip = BillSlip(2, YearMonth.of(2026, 12), "1".repeat(44), Money(10_500), day(12, 17))
private val purchase = expense(id = 1, cents = 90_000, date = day(11, 10), accountId = null, cardId = 1)
    .copy(installments = 3)

private fun book() = ledger(purchase).copy(commitments = listOf(rent, net, fee), slips = listOf(netSlip))

/** Hoje é 15/12/2026; o cartão fecha dia 25 e vence dia 5. */
class CalendarTest {
    private fun month(payday: Int? = null) = book().calendar(day(12, 1), day(12, 31), today, payday)

    @Test
    fun `lists bills, income, invoice and closing in date order`() {
        val entries = month(payday = 30)

        assertEquals(entries.sortedBy { it.date }, entries)
        assertEquals(
            listOf(
                day(12, 5) to CalendarKind.INVOICE,
                day(12, 10) to CalendarKind.PAYABLE,
                day(12, 17) to CalendarKind.BOLETO,
                day(12, 22) to CalendarKind.RECEIVABLE,
                day(12, 25) to CalendarKind.CLOSING,
                day(12, 30) to CalendarKind.PAYDAY,
            ),
            entries.map { it.date to it.kind },
        )
    }

    @Test
    fun `installments appear inside the invoice, not on their own`() {
        val invoice = month().single { it.kind == CalendarKind.INVOICE }

        assertEquals(Money(30_000), invoice.amount)
        assertTrue(month().none { it.title == "Mercado" })
    }

    @Test
    fun `what was settled stays on the calendar as done`() {
        val book = book().copy(settlements = listOf(Settlement(1, YearMonth.of(2026, 12))))

        assertTrue(book.calendar(day(12, 10), day(12, 10), today, null).single().done)
    }

    @Test
    fun `payday at the end of a short month still appears`() {
        val entries = ledger().calendar(day(2, 1, 2027), day(2, 28, 2027), today, 31)

        assertEquals(day(2, 28, 2027), entries.single { it.kind == CalendarKind.PAYDAY }.date)
    }

    @Test
    fun `a transaction dated ahead is shown as scheduled`() {
        val entries = ledger(expense(id = 1, cents = 4_000, date = day(12, 20), description = "Curso"))
            .calendar(day(12, 1), day(12, 31), today, null)

        assertEquals(CalendarKind.SCHEDULED, entries.single().kind)
        assertEquals("Curso", entries.single().title)
    }

    @Test
    fun `reminds what is overdue or due within the chosen days`() {
        val reminders = book().reminders(today, daysBefore = 3)

        assertEquals(listOf("Fatura Roxinho", "Aluguel", "Internet"), reminders.map { it.title })
        assertEquals("Vencido em 10/12", reminders[1].text)
        assertEquals("Vence em 17/12", reminders.last().text)
    }

    @Test
    fun `reminds the closing and the due date of the invoice`() {
        assertTrue(book().reminders(day(12, 24), daysBefore = 1).any { it.text == "Fecha em 25/12" })
        assertTrue(book().reminders(day(12, 4), daysBefore = 1).any { it.text == "Vence em 05/12" })
    }

    @Test
    fun `reminder keys stay the same across days and paid bills stay quiet`() {
        val paid = book().copy(settlements = listOf(Settlement(1, YearMonth.of(2026, 12))))

        assertTrue(paid.reminders(today, 3).none { it.title == "Aluguel" })
        assertEquals(book().reminders(today, 3).map { it.key }, book().reminders(today.plusDays(1), 3).map { it.key })
    }
}
