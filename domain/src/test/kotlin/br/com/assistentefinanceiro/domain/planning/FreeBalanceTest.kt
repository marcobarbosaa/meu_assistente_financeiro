package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.inter
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.picpay
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

private fun bill(
    id: Long = 1,
    cents: Long = 10_000,
    due: LocalDate = day(12, 20),
    monthly: Boolean = false,
) = Commitment(id = id, description = "Internet", amount = Money(cents), firstDue = due, monthly = monthly)

private fun purchase(cents: Long, date: LocalDate = today, installments: Int = 1) =
    expense(cents = cents, date = date, accountId = null, cardId = 1).copy(installments = installments)

private fun move(type: TransactionType, cents: Long, date: LocalDate, from: Long = 1, to: Long? = null) =
    Transaction(type = type, amount = Money(cents), date = date, description = "", accountId = from, toAccountId = to)

/** Hoje é 15/12/2026; a conta Inter começa com R$ 1.000,00. */
class FreeBalanceTest {
    private val options = PlanningOptions(horizon = Horizon.END_OF_MONTH)

    @Test
    fun `the horizon ends the day before the next payday`() {
        assertEquals(day(1, 4, 2027), horizonEnd(Horizon.NEXT_PAYDAY, today, 5))
        assertEquals(day(12, 19), horizonEnd(Horizon.NEXT_PAYDAY, today, 20))
        // No próprio dia do salário o período vai até o pagamento seguinte.
        assertEquals(day(1, 14, 2027), horizonEnd(Horizon.NEXT_PAYDAY, today, 15))
        assertEquals(day(2, 27), horizonEnd(Horizon.NEXT_PAYDAY, day(1, 31), 31))
        assertEquals(day(12, 31), horizonEnd(Horizon.NEXT_PAYDAY, today, null))
        assertEquals(day(1, 13, 2027), horizonEnd(Horizon.NEXT_30_DAYS, today, null))
    }

    @Test
    fun `subtracts the open invoice even when it is due after the period`() {
        val free = ledger(purchase(30_000)).freeBalance(today, options)

        assertEquals(Money(30_000), free.invoices)
        assertEquals(Money(70_000), free.free)
    }

    @Test
    fun `installments beyond the open invoice are shown but not subtracted`() {
        val free = ledger(purchase(30_000, installments = 3)).freeBalance(today, options)

        assertEquals(Money(10_000), free.invoices)
        assertEquals(Money(20_000), free.laterInstallments)
    }

    @Test
    fun `accounts left out of the free balance do not count`() {
        val book = ledger().copy(accounts = listOf(inter, picpay.copy(openingBalance = Money(50_000), inFreeBalance = false)))

        assertEquals(Money(100_000), book.freeBalance(today, options).balance)
    }

    @Test
    fun `pending bills within the period are subtracted, including overdue ones`() {
        val book = ledger().copy(
            commitments = listOf(bill(1, 10_000, day(12, 1)), bill(2, 5_000, day(12, 31)), bill(3, 7_000, day(1, 1, 2027))),
        )

        assertEquals(Money(15_000), book.freeBalance(today, options).commitments)
    }

    @Test
    fun `a settled month is not subtracted again, even if the due day changes`() {
        val book = ledger().copy(
            commitments = listOf(bill(due = day(11, 10), monthly = true).copy(firstDue = day(11, 12))),
            settlements = listOf(Settlement(1, YearMonth.of(2026, 11))),
        )

        assertEquals(listOf(day(12, 12)), book.pendingOccurrences(day(12, 31)).map { it.due })
        assertEquals(Money(10_000), book.freeBalance(today, options).commitments)
    }

    @Test
    fun `a monthly bill stops after its last due date`() {
        val book = ledger().copy(
            commitments = listOf(bill(due = day(12, 20), monthly = true).copy(lastDue = day(1, 20, 2027))),
        )

        assertEquals(listOf(day(12, 20), day(1, 20, 2027)), book.pendingOccurrences(day(6, 1, 2027)).map { it.due })
    }

    @Test
    fun `future entries are subtracted once, and a scheduled card payment is not`() {
        val book = ledger(
            purchase(20_000),
            expense(cents = 4_000, date = day(12, 28)),
            move(TransactionType.CARD_PAYMENT, 20_000, day(12, 29)).copy(cardId = 1),
        )

        val free = book.freeBalance(today, options)

        assertEquals(Money(4_000), free.scheduled)
        assertEquals(Money(76_000), free.free)
    }

    @Test
    fun `receivables count only when asked to`() {
        val salary = bill(cents = 300_000).copy(kind = CommitmentKind.RECEIVABLE)
        val book = ledger(move(TransactionType.INCOME, 2_000, day(12, 30))).copy(commitments = listOf(salary))

        assertEquals(Money(0), book.freeBalance(today, options).receivables)
        assertEquals(Money(302_000), book.freeBalance(today, options.copy(includeReceivables = true)).receivables)
    }

    @Test
    fun `a bill with a variable amount makes the result an estimate`() {
        val book = ledger().copy(commitments = listOf(bill().copy(estimated = true)))

        assertTrue(book.freeBalance(today, options).estimated)
        assertFalse(ledger().freeBalance(today, options).estimated)
    }

    @Test
    fun `the daily limit splits what is free over the remaining days`() {
        // 17 dias, de 15 a 31/12.
        val book = ledger()
        val limit = book.dailyLimit(today, book.freeBalance(today, options))

        assertEquals(17, limit.days)
        assertEquals(Money(5_882), limit.perDay)
        assertEquals(Money(0), limit.spentToday)
    }

    @Test
    fun `spending today consumes today's share without shrinking it`() {
        val book = ledger(expense(cents = 1_700))
        val limit = book.dailyLimit(today, book.freeBalance(today, options))

        assertEquals(Money(5_882), limit.perDay)
        assertEquals(Money(1_700), limit.spentToday)
        assertEquals(Money(4_182), limit.left)
    }

    @Test
    fun `paying a registered bill today is not discretionary spending`() {
        val paid = expense(id = 9, cents = 10_000)
        val book = ledger(paid).copy(
            commitments = listOf(bill()),
            settlements = listOf(Settlement(1, YearMonth.of(2026, 12), 9)),
        )

        assertEquals(Money(0), book.dailyLimit(today, book.freeBalance(today, options)).spentToday)
    }

    @Test
    fun `there is no daily limit when nothing is free`() {
        val book = ledger(expense(cents = 200_000, date = day(12, 1)))

        assertEquals(Money(0), book.dailyLimit(today, book.freeBalance(today, options)).perDay)
    }

    @Test
    fun `suggests the entry that looks like the payment and is not used yet`() {
        val match = expense(id = 1, cents = 10_000, date = day(12, 18))
        val used = expense(id = 2, cents = 10_000, date = day(12, 19))
        val book = ledger(match, used, expense(id = 3, cents = 9_000)).copy(
            commitments = listOf(bill(), bill(id = 2)),
            settlements = listOf(Settlement(2, YearMonth.of(2026, 12), 2)),
        )

        val occurrence = book.pendingOccurrences(day(12, 31)).single()

        assertEquals(listOf(match), book.paymentCandidates(occurrence))
    }

    @Test
    fun `a scheduled card payment above the known invoices leaves the account anyway`() {
        val book = ledger(purchase(20_000), move(TransactionType.CARD_PAYMENT, 80_000, day(12, 29)).copy(cardId = 1))

        val free = book.freeBalance(today, options)

        assertEquals(Money(20_000), free.free)
    }

    @Test
    fun `receivables that are late or look already received are not added again`() {
        val late = bill(1, 500_000, day(12, 5)).copy(kind = CommitmentKind.RECEIVABLE)
        val arrived = bill(2, 7_000, day(12, 16)).copy(kind = CommitmentKind.RECEIVABLE)
        val book = ledger(move(TransactionType.INCOME, 7_000, day(12, 15)))
            .copy(commitments = listOf(late, arrived))

        assertEquals(Money(0), book.freeBalance(today, options.copy(includeReceivables = true)).receivables)
    }

    @Test
    fun `rescheduling a settled one-off bill makes it pending again`() {
        val book = ledger().copy(
            commitments = listOf(bill(due = day(12, 20))),
            settlements = listOf(Settlement(1, YearMonth.of(2026, 1))),
        )

        assertEquals(listOf(day(12, 20)), book.pendingOccurrences(day(12, 31)).map { it.due })
    }

    @Test
    fun `the last month counts whatever day was picked for it`() {
        val book = ledger().copy(
            commitments = listOf(bill(due = day(12, 20), monthly = true).copy(lastDue = day(2, 1, 2027))),
        )

        assertEquals(
            listOf(day(12, 20), day(1, 20, 2027), day(2, 20, 2027)),
            book.pendingOccurrences(day(6, 1, 2027)).map { it.due },
        )
    }

    @Test
    fun `an installment that falls in a later invoice is not spending of today`() {
        val book = ledger(purchase(30_000, installments = 3).copy(paidInstallments = 1))

        assertEquals(Money(0), book.dailyLimit(today, book.freeBalance(today, options)).spentToday)
    }

    @Test
    fun `an uncertain receivable marks only the receivables as estimated`() {
        val salary = bill(due = day(12, 20)).copy(kind = CommitmentKind.RECEIVABLE, estimated = true)
        val free = ledger().copy(commitments = listOf(salary))
            .freeBalance(today, options.copy(includeReceivables = true))

        assertFalse(free.estimated)
        assertTrue(free.receivablesEstimated)
    }

    @Test
    fun `flags the bills that look already paid`() {
        val book = ledger(expense(id = 4, cents = 10_000, date = day(12, 19))).copy(commitments = listOf(bill()))

        assertEquals(1, book.likelyPaid(day(12, 31)).size)
    }
}
