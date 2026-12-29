package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth

private val Zero = Money(0)

private fun Iterable<Money>.total() = fold(Zero, Money::plus)

private fun Transaction.effectOnAccount(accountId: Long): Money = when {
    this.accountId == accountId -> when (type) {
        TransactionType.INCOME, TransactionType.REFUND -> amount
        TransactionType.EXPENSE, TransactionType.TRANSFER, TransactionType.CARD_PAYMENT -> -amount
    }
    toAccountId == accountId && type == TransactionType.TRANSFER -> amount
    else -> Zero
}

/** Saldo registrado da conta: saldo inicial mais os lançamentos até [upTo]. */
fun Ledger.balanceOf(accountId: Long, upTo: LocalDate): Money {
    val opening = accounts.firstOrNull { it.id == accountId }?.openingBalance ?: Zero
    return opening + transactions.filter { it.date <= upTo }.map { it.effectOnAccount(accountId) }.total()
}

fun Ledger.totalBalance(upTo: LocalDate): Money = accounts.map { balanceOf(it.id, upTo) }.total()

/** Compras menos estornos e pagamentos, sem separar por fatura. */
fun Ledger.outstandingOf(cardId: Long, upTo: LocalDate): Money = transactions
    .filter { it.cardId == cardId && it.date <= upTo }
    .map { if (it.type == TransactionType.EXPENSE) it.amount else -it.amount }
    .total()

/** Estimativa: depende de todos os lançamentos do cartão terem sido registrados. */
fun Ledger.availableLimit(card: Card, upTo: LocalDate): Money? = card.limit?.minus(outstandingOf(card.id, upTo))

data class MonthSummary(val income: Money, val expenses: Money) {
    val result: Money get() = income - expenses
}

/** Transferências e pagamentos de fatura não são receita nem despesa. */
fun Ledger.monthSummary(month: YearMonth): MonthSummary {
    val inMonth = transactions.filter { YearMonth.from(it.date) == month }
    return MonthSummary(
        income = inMonth.filter { it.type == TransactionType.INCOME }.map { it.amount }.total(),
        expenses = inMonth.map {
            when (it.type) {
                TransactionType.EXPENSE -> it.amount
                TransactionType.REFUND -> -it.amount
                else -> Zero
            }
        }.total(),
    )
}
