package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.food
import br.com.assistentefinanceiro.domain.health
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Budget
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun day(day: Int, month: Int = 12) = LocalDate.of(2026, month, day)

private val december = YearMonth.of(2026, 12)

private fun budget(cents: Long, category: Long? = null, month: Int = 12, recurring: Boolean = true) =
    Budget(categoryId = category, month = YearMonth.of(2026, month), amount = Money(cents), recurring = recurring)

/** Hoje é 15/12/2026. */
class BudgetTest {
    @Test
    fun `a repeated budget lasts until another one, a single one only in its month`() {
        val book = ledger().copy(
            budgets = listOf(budget(1_000, month = 9), budget(5_000, month = 11, recurring = false), budget(2_000, month = 12)),
        )

        assertEquals(Money(1_000), book.budgetFor(null, YearMonth.of(2026, 10))?.amount)
        assertEquals(Money(5_000), book.budgetFor(null, YearMonth.of(2026, 11))?.amount)
        assertEquals(Money(2_000), book.budgetFor(null, YearMonth.of(2027, 3))?.amount)
        assertNull(book.budgetFor(null, YearMonth.of(2026, 8)))
    }

    @Test
    fun `a zero amount stops the repetition without erasing history`() {
        val book = ledger().copy(budgets = listOf(budget(1_000, month = 9), budget(0, month = 11)))

        assertNull(book.budgetFor(null, december))
        assertEquals(Money(1_000), book.budgetFor(null, YearMonth.of(2026, 10))?.amount)
    }

    @Test
    fun `counts expenses less refunds, splits by category, nothing that is not spending`() {
        val split = expense(id = 2, cents = 3_000, categoryId = null)
            .copy(splits = listOf(Split(food.id, Money(1_000)), Split(health.id, Money(2_000))))
        val refund = expense(id = 3, cents = 500).copy(type = TransactionType.REFUND)
        val transfer = expense(id = 4, cents = 9_000).copy(type = TransactionType.TRANSFER, toAccountId = 2)
        val book = ledger(
            expense(id = 1, cents = 2_000), split, refund, transfer,
            expense(id = 5, cents = 7_000, date = day(30, 11)), expense(id = 6, cents = 4_000, date = day(20)),
        ).copy(budgets = listOf(budget(10_000), budget(3_000, food.id)))

        val (general, byFood) = book.budgetUsage(december, today)

        assertEquals(Money(4_500), general.used)
        assertEquals(Money(5_500), general.remaining)
        assertEquals(45, general.percent)
        assertEquals(Money(2_500), byFood.used)
        assertEquals(BudgetStatus.NEAR, byFood.status)
    }

    @Test
    fun `over the limit only above one hundred percent`() {
        fun status(spent: Long) = ledger(expense(id = 1, cents = spent)).copy(budgets = listOf(budget(1_000)))
            .budgetUsage(december, today).single().status

        assertEquals(BudgetStatus.WITHIN, status(799))
        assertEquals(BudgetStatus.NEAR, status(800))
        assertEquals(BudgetStatus.NEAR, status(1_000))
        assertEquals(BudgetStatus.OVER, status(1_001))
    }

    @Test
    fun `projects the pace of variable spending and takes planned amounts as they are`() {
        val rent = Commitment(1, description = "Aluguel", amount = Money(10_000), firstDue = day(5))
        val internet = Commitment(2, description = "Internet", amount = Money(5_000), firstDue = day(20))
        val book = ledger(
            expense(id = 1, cents = 1_500), expense(id = 2, cents = 10_000, date = day(5)),
            expense(id = 3, cents = 700, date = day(28)),
        ).copy(
            commitments = listOf(rent, internet), settlements = listOf(Settlement(1, december, 2)),
            budgets = listOf(budget(50_000)),
        )

        // 10.000 pago + 1.500 × 31 ÷ 15 + 700 agendado + 5.000 previsto.
        assertEquals(Money(18_800), book.budgetUsage(december, today).single().projected)
        assertNull(book.budgetUsage(december, day(6)).single().projected)
        assertNull(book.budgetUsage(YearMonth.of(2026, 11), today).firstOrNull()?.projected)
    }

    @Test
    fun `history lists only the months that had a budget`() {
        val book = ledger(expense(id = 1, cents = 900, date = day(10, 10))).copy(budgets = listOf(budget(1_000, month = 10)))

        val history = book.budgetHistory(null, december, today)

        assertEquals(listOf(10, 11), history.map { it.first.monthValue })
        assertEquals(Money(900), history.first().second.used)
    }
}
