package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money

enum class TransactionError(val message: String) {
    AMOUNT("Informe um valor entre R$ 0,01 e R$ 1 bilhão."),
    SOURCE("Escolha de onde saiu ou para onde entrou o dinheiro."),
    DESTINATION("Escolha um destino diferente da origem."),
    SPLITS("A divisão precisa de duas ou mais partes que somem o valor."),
}

fun Ledger.validate(transaction: Transaction): List<TransactionError> = buildList {
    val account = accounts.any { it.id == transaction.accountId }
    val card = cards.any { it.id == transaction.cardId }
    val noCard = transaction.cardId == null

    val amountOk = transaction.amount > Money(0) && transaction.amount.withinLimit
    if (!amountOk) add(TransactionError.AMOUNT)

    val sourceOk = when (transaction.type) {
        TransactionType.EXPENSE, TransactionType.REFUND ->
            (account && noCard) || (card && transaction.accountId == null)
        TransactionType.INCOME, TransactionType.TRANSFER -> account && noCard
        TransactionType.CARD_PAYMENT -> account
    }
    if (!sourceOk) add(TransactionError.SOURCE)

    val destinationOk = when (transaction.type) {
        TransactionType.TRANSFER ->
            transaction.toAccountId != transaction.accountId && accounts.any { it.id == transaction.toAccountId }
        TransactionType.CARD_PAYMENT -> card && transaction.toAccountId == null
        else -> transaction.toAccountId == null
    }
    if (!destinationOk) add(TransactionError.DESTINATION)

    val splits = transaction.splits
    val splittable = transaction.type != TransactionType.TRANSFER && transaction.type != TransactionType.CARD_PAYMENT
    if (splits.isNotEmpty()) {
        // amountOk vem antes da soma: as partes ficam limitadas ao total.
        val valid = splittable && amountOk &&
            splits.size >= 2 &&
            splits.all { it.amount > Money(0) && it.amount <= transaction.amount } &&
            splits.fold(0L) { sum, split -> Math.addExact(sum, split.amount.cents) } == transaction.amount.cents
        if (!valid) add(TransactionError.SPLITS)
    }
}
