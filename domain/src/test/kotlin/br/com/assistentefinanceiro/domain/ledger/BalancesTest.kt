package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.nubankCard
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.YearMonth

class BalancesTest {
    private val salary = expense(cents = 300_000).copy(type = TransactionType.INCOME, categoryId = null)
    private val refund = expense(cents = 500).copy(type = TransactionType.REFUND)
    private val transfer = expense(cents = 20_000).copy(type = TransactionType.TRANSFER, toAccountId = 2, categoryId = null)
    private val onCard = expense(cents = 7_000, accountId = null, cardId = 1)
    private val payment = expense(cents = 4_000, cardId = 1).copy(type = TransactionType.CARD_PAYMENT, categoryId = null)
    private val all = ledger(salary, expense(cents = 10_000), refund, transfer, onCard, payment)

    @Test
    fun `account balance applies every movement of the account`() {
        // 1000,00 + 3000,00 - 100,00 + 5,00 - 200,00 - 40,00
        assertEquals(Money(366_500), all.balanceOf(1, today))
        assertEquals(Money(20_000), all.balanceOf(2, today))
        assertEquals(Money(386_500), all.totalBalance(today))
    }

    @Test
    fun `future dated movements do not change today's balance`() {
        val later = ledger(expense(cents = 10_000, date = today.plusDays(1)))

        assertEquals(Money(100_000), later.balanceOf(1, today))
    }

    @Test
    fun `future dated card movements do not change today's outstanding`() {
        val later = ledger(onCard, payment.copy(date = today.plusDays(3)))

        assertEquals(Money(7_000), later.outstandingOf(1, today))
        assertEquals(Money(493_000), later.availableLimit(nubankCard, today))
    }

    @Test
    fun `card outstanding discounts refunds and payments`() {
        val cardRefund = expense(cents = 1_000, accountId = null, cardId = 1).copy(type = TransactionType.REFUND)
        val withRefund = ledger(onCard, payment.copy(invoice = nubankCard.invoiceMonthOf(today)), cardRefund)

        assertEquals(Money(2_000), withRefund.outstandingOf(1, today))
        assertEquals(Money(498_000), withRefund.availableLimit(nubankCard, today))
        assertEquals(null, withRefund.availableLimit(nubankCard.copy(limit = null), today))
    }

    @Test
    fun `month summary ignores transfers and invoice payments and discounts refunds`() {
        val summary = all.monthSummary(YearMonth.of(2026, 12))

        assertEquals(Money(300_000), summary.income)
        assertEquals(Money(16_500), summary.expenses)
        assertEquals(Money(283_500), summary.result)
    }

    @Test
    fun `month summary only counts the month`() {
        val other = ledger(expense(date = today.minusMonths(1)))

        assertEquals(Money(0), other.monthSummary(YearMonth.of(2026, 12)).expenses)
    }
}
