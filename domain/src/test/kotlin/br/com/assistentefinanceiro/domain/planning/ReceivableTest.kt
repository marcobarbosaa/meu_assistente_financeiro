package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.food
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.ReceivableKind
import br.com.assistentefinanceiro.domain.model.ReceivablePayment
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private val loan = Receivable(
    id = 1, kind = ReceivableKind.LOAN, person = "Ana", description = "Conserto", amount = Money(30_000),
    since = today.minusDays(10), due = today.plusDays(5),
)

private fun refund(id: Long, cents: Long) = expense(id = id, cents = cents).copy(type = TransactionType.REFUND)

/** Hoje é 15/12/2026. */
class ReceivableTest {
    private fun book(receivable: Receivable = loan, vararg payments: ReceivablePayment) =
        ledger().copy(receivables = listOf(receivable), receivablePayments = payments.toList())

    @Test
    fun `status follows what was paid and the due date`() {
        assertEquals(ReceivableStatus.PENDING, book().statusOf(loan, today))
        assertEquals(ReceivableStatus.OVERDUE, book().statusOf(loan, today.plusDays(6)))
        val part = book(loan, ReceivablePayment(1, 1, Money(10_000), today))
        assertEquals(ReceivableStatus.PARTIAL, part.statusOf(loan, today))
        assertEquals(Money(20_000), part.outstanding(loan))
        assertEquals(ReceivableStatus.RECEIVED, book(loan, ReceivablePayment(1, 1, Money(30_000), today)).statusOf(loan, today))
        val off = loan.copy(writtenOff = true)
        assertEquals(ReceivableStatus.WRITTEN_OFF, book(off).statusOf(off, today))
        assertEquals(Money(0), book(off).outstanding(off))
    }

    @Test
    fun `a linked payment is worth what its transaction says now`() {
        val book = ledger(refund(7, 12_000)).copy(
            receivables = listOf(loan), receivablePayments = listOf(ReceivablePayment(1, 1, Money(10_000), today, 7)),
        )

        assertEquals(Money(18_000), book.outstanding(loan))
    }

    @Test
    fun `money given back is a refund, an expected payment is income`() {
        val draft = book().receivableDraft(loan, today)
        assertEquals(TransactionType.REFUND, draft.type)
        assertEquals(Money(30_000), draft.amount)

        val expected = loan.copy(kind = ReceivableKind.EXPECTED)
        assertEquals(TransactionType.INCOME, book(expected).receivableDraft(expected, today).type)

        // A compra dividida devolve à mesma categoria, para o orçamento dela.
        val split = loan.copy(kind = ReceivableKind.SPLIT, transactionId = 3)
        val bought = ledger(expense(id = 3, categoryId = food.id)).copy(receivables = listOf(split))
        assertEquals(food.id, bought.receivableDraft(split, today).categoryId)
    }

    @Test
    fun `is on the calendar and, when asked, in the free balance`() {
        val book = book(loan, ReceivablePayment(1, 1, Money(10_000), today))

        val entry = book.calendar(today, today.plusDays(10), today, null).single()
        assertEquals(CalendarKind.RECEIVABLE, entry.kind)
        assertEquals(Money(20_000), entry.amount)
        assertEquals(1L, entry.receivableId)

        assertEquals(Money(0), book.freeBalance(today, PlanningOptions()).receivables)
        assertEquals(Money(20_000), book.freeBalance(today, PlanningOptions(includeReceivables = true)).receivables)
    }

    @Test
    fun `a transaction that paid a debt does not also pay a bill`() {
        val book = ledger(expense(id = 7, cents = 10_000).copy(type = TransactionType.INCOME)).copy(
            receivables = listOf(loan), receivablePayments = listOf(ReceivablePayment(1, 1, Money(10_000), today, 7)),
            commitments = listOf(Commitment(1, br.com.assistentefinanceiro.domain.model.CommitmentKind.RECEIVABLE, "Aluguel", Money(10_000), today)),
        )

        assertTrue(book.paymentCandidates(book.pendingOccurrences(today).single()).isEmpty())
    }

    @Test
    fun `refuses incomplete entries`() {
        val empty = loan.copy(person = " ", amount = Money(0), due = loan.since.minusDays(1))

        assertEquals(listOf(ReceivableError.PERSON, ReceivableError.AMOUNT, ReceivableError.DUE), empty.validate())
        assertEquals(listOf(ReceivableError.ABOVE), book().validatePayment(ReceivablePayment(0, 1, Money(30_001), today)))
    }
}
