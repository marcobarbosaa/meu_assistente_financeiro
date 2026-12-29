package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ValidationTest {
    private val book = ledger()

    @Test
    fun `accepts a plain expense on an account or on a card`() {
        assertEquals(emptyList<TransactionError>(), book.validate(expense()))
        assertEquals(emptyList<TransactionError>(), book.validate(expense(accountId = null, cardId = 1)))
    }

    @Test
    fun `refuses zero and negative amounts`() {
        assertEquals(listOf(TransactionError.AMOUNT), book.validate(expense(cents = 0)))
        assertEquals(listOf(TransactionError.AMOUNT), book.validate(expense(cents = -1)))
    }

    @Test
    fun `an expense needs exactly one existing source`() {
        assertEquals(listOf(TransactionError.SOURCE), book.validate(expense(accountId = null)))
        assertEquals(listOf(TransactionError.SOURCE), book.validate(expense(cardId = 1)))
        assertEquals(listOf(TransactionError.SOURCE), book.validate(expense(accountId = 99)))
    }

    @Test
    fun `income goes to an account`() {
        val income = expense(accountId = null, cardId = 1).copy(type = TransactionType.INCOME)

        assertEquals(listOf(TransactionError.SOURCE), book.validate(income))
    }

    @Test
    fun `a transfer needs two different accounts`() {
        val transfer = expense().copy(type = TransactionType.TRANSFER, categoryId = null)

        assertEquals(listOf(TransactionError.DESTINATION), book.validate(transfer))
        assertEquals(listOf(TransactionError.DESTINATION), book.validate(transfer.copy(toAccountId = 1)))
        assertEquals(emptyList<TransactionError>(), book.validate(transfer.copy(toAccountId = 2)))
    }

    @Test
    fun `an invoice payment needs the paying account and the card`() {
        val payment = expense().copy(type = TransactionType.CARD_PAYMENT, categoryId = null)

        assertEquals(listOf(TransactionError.DESTINATION), book.validate(payment))
        assertEquals(emptyList<TransactionError>(), book.validate(payment.copy(cardId = 1)))
    }

    @Test
    fun `splits need two positive parts that add up to the amount`() {
        fun split(vararg cents: Long) = expense(cents = 1_000, categoryId = null)
            .copy(splits = cents.map { Split(1, Money(it)) })

        assertEquals(emptyList<TransactionError>(), book.validate(split(400, 600)))
        assertEquals(listOf(TransactionError.SPLITS), book.validate(split(1_000)))
        assertEquals(listOf(TransactionError.SPLITS), book.validate(split(400, 500)))
        assertEquals(listOf(TransactionError.SPLITS), book.validate(split(1_200, -200)))
    }
}
