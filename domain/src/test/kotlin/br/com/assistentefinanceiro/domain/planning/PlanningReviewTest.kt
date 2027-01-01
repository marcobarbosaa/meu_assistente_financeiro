package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.importing.ImportTarget
import br.com.assistentefinanceiro.domain.importing.RowStatus
import br.com.assistentefinanceiro.domain.importing.Statement
import br.com.assistentefinanceiro.domain.importing.StatementRow
import br.com.assistentefinanceiro.domain.importing.preview
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.ledger.capture
import br.com.assistentefinanceiro.domain.ledger.counterpartFor
import br.com.assistentefinanceiro.domain.ledger.matchesFor
import br.com.assistentefinanceiro.domain.model.Budget
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Goal
import br.com.assistentefinanceiro.domain.model.GoalEntry
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.ReceivableKind
import br.com.assistentefinanceiro.domain.model.ReceivablePayment
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.YearMonth

private val debt = Receivable(
    id = 1, kind = ReceivableKind.LOAN, person = "Ana", amount = Money(30_000),
    since = today.minusDays(20), due = today.plusDays(5),
)

private fun entry(id: Long, cents: Long, type: TransactionType, date: java.time.LocalDate = today) =
    expense(id = id, cents = cents, date = date).copy(type = type, categoryId = null)

/** Casos apontados pela revisão. Hoje é 15/12/2026. */
class PlanningReviewTest {
    @Test
    fun `a bank entry and the refund of the same money are offered to each other`() {
        val refunded = ledger(entry(1, 10_000, TransactionType.REFUND))
        val arrived = capture(cents = 10_000, type = TransactionType.INCOME).copy(date = today)

        assertEquals(listOf(1L), refunded.matchesFor(arrived).map { it.id })

        // E o contrário: entrou como receita antes, a dívida ainda o oferece.
        val income = ledger(entry(1, 30_000, TransactionType.INCOME)).copy(receivables = listOf(debt))
        assertEquals(listOf(1L), income.receiptCandidates(debt).map { it.id })
    }

    @Test
    fun `partial payments are offered too, the exact one first`() {
        val book = ledger(
            entry(1, 10_000, TransactionType.REFUND), entry(2, 30_000, TransactionType.REFUND, today.minusDays(3)),
            entry(3, 30_001, TransactionType.REFUND), entry(4, 500, TransactionType.EXPENSE),
        ).copy(receivables = listOf(debt))

        assertEquals(listOf(2L, 1L), book.receiptCandidates(debt).map { it.id })
    }

    @Test
    fun `money that already arrived is not expected again`() {
        val book = ledger(entry(1, 30_000, TransactionType.INCOME)).copy(receivables = listOf(debt))

        assertEquals(Money(0), book.freeBalance(today, PlanningOptions(includeReceivables = true)).receivables)
    }

    @Test
    fun `repayments and bills already paid are not extrapolated`() {
        val rent = Commitment(1, description = "Aluguel", amount = Money(10_000), firstDue = today.minusDays(10))
        val book = ledger(
            expense(id = 1, cents = 1_500), expense(id = 2, cents = 10_000, date = today.minusDays(10)),
            entry(3, 1_000, TransactionType.REFUND, today.minusDays(10)),
        ).copy(
            commitments = listOf(rent),
            budgets = listOf(Budget(categoryId = null, month = YearMonth.of(2026, 12), amount = Money(50_000))),
        )

        // 10.000 da conta, menos 1.000 devolvidos, mais 1.500 × 31 ÷ 15.
        assertEquals(Money(12_100), book.budgetUsage(YearMonth.of(2026, 12), today).single().projected)
    }

    @Test
    fun `an entry that paid a debt does not become half of a transfer`() {
        val book = ledger(entry(7, 30_000, TransactionType.INCOME)).copy(
            receivables = listOf(debt), receivablePayments = listOf(ReceivablePayment(1, 1, Money(30_000), today, 7)),
        )

        val row = StatementRow(today, Money(-30_000), "Pix enviado")
        val preview = book.preview(Statement(listOf(row)), ImportTarget(accountId = 2), today).single()
        assertNotEquals(RowStatus.OWN_TRANSFER, preview.status)

        val leaving = capture(institution = "picpay", cents = 30_000).copy(date = today)
        assertNull(book.counterpartFor(leaving))
    }

    @Test
    fun `money dated ahead for a debt is shown once and not as received`() {
        val ahead = entry(7, 30_000, TransactionType.INCOME, today.plusDays(3))
        fun book(receivable: Receivable) = ledger(ahead).copy(
            receivables = listOf(receivable),
            receivablePayments = listOf(ReceivablePayment(1, 1, Money(30_000), today, 7)),
        )

        val dated = book(debt).calendar(today, today.plusDays(10), today, null).single()
        assertEquals(false, dated.done)
        assertEquals(Money(30_000), dated.amount)

        val undated = book(debt.copy(due = null)).calendar(today, today.plusDays(10), today, null).single()
        assertEquals(CalendarKind.SCHEDULED, undated.kind)
    }

    @Test
    fun `a repayment does not hide what was spent today`() {
        val book = ledger(expense(id = 1, cents = 10_000), entry(7, 30_000, TransactionType.REFUND)).copy(
            receivables = listOf(debt), receivablePayments = listOf(ReceivablePayment(1, 1, Money(30_000), today, 7)),
        )

        val free = book.freeBalance(today, PlanningOptions())

        assertEquals(Money(10_000), book.dailyLimit(today, free).spentToday)
    }

    @Test
    fun `a linked payment shows the date its entry has now`() {
        val book = ledger(entry(7, 30_000, TransactionType.REFUND, today.minusDays(2)))

        assertEquals(today.minusDays(2), book.dateOf(ReceivablePayment(1, 1, Money(30_000), today, 7)))
    }

    private val december = YearMonth.of(2026, 12)

    private fun repaid(receivable: Receivable, vararg transactions: Transaction) = ledger(*transactions).copy(
        receivables = listOf(receivable),
        receivablePayments = listOf(ReceivablePayment(1, receivable.id, receivable.amount, today, 2)),
    )

    @Test
    fun `a refund of a split purchase gives back to each category`() {
        val purchase = expense(id = 1, cents = 9_000, categoryId = null)
            .copy(splits = listOf(Split(1, Money(6_000)), Split(2, Money(3_000))))
        val share = debt.copy(kind = ReceivableKind.SPLIT, amount = Money(3_000), since = today, transactionId = 1)
        val book = repaid(share, purchase, entry(2, 3_000, TransactionType.REFUND)).copy(
            budgets = listOf(
                Budget(categoryId = 1, month = december, amount = Money(50_000)),
                Budget(categoryId = 2, month = december, amount = Money(50_000)),
            ),
        )

        val used = book.budgetUsage(december, today).associate { it.categoryId to it.used }

        assertEquals(mapOf(1L to Money(4_000), 2L to Money(2_000)), used)
    }

    @Test
    fun `repaying an older loan does not lower this month's spending`() {
        val general = listOf(Budget(categoryId = null, month = december, amount = Money(50_000)))
        fun used(since: java.time.LocalDate) = repaid(
            debt.copy(since = since), expense(id = 1, cents = 40_000), entry(2, 30_000, TransactionType.REFUND),
        ).copy(budgets = general).budgetUsage(december, today).single().used

        assertEquals(Money(40_000), used(today.minusMonths(2)))
        // Emprestado e devolvido no mesmo mês, o gasto se anula.
        assertEquals(Money(10_000), used(today.minusDays(5)))
    }

    @Test
    fun `part of a debt that arrived without being linked is not expected again`() {
        val book = ledger(
            entry(1, 10_000, TransactionType.INCOME).copy(description = "Pix recebido Ana Souza"),
            entry(2, 4_000, TransactionType.REFUND),
            entry(3, 5_000, TransactionType.INCOME).copy(description = "Salário"),
            entry(4, 1_000, TransactionType.INCOME).copy(description = "Banana Ltda"),
        ).copy(receivables = listOf(debt))

        val free = book.freeBalance(today, PlanningOptions(includeReceivables = true))

        assertEquals(Money(16_000), free.receivables)
    }

    @Test
    fun `contributions in a single month are not a pace`() {
        val trip = Goal(id = 1, name = "Viagem", target = Money(100_000))
        val book = ledger().copy(
            goals = listOf(trip),
            goalEntries = listOf(
                GoalEntry(1, 1, Money(20_000), today.minusDays(3)),
                GoalEntry(2, 1, Money(20_000), today),
            ),
        )

        assertNull(book.goalProgress(trip, today).forecast)
    }
}
