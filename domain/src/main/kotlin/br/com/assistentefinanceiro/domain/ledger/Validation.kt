package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money

const val MAX_INSTALLMENTS = 72

enum class TransactionError(val message: String) {
    AMOUNT("Informe um valor entre R$ 0,01 e R$ 1 bilhão."),
    SOURCE("Escolha de onde saiu ou para onde entrou o dinheiro."),
    DESTINATION("Escolha um destino diferente da origem."),
    SPLITS("A divisão precisa de duas ou mais partes que somem o valor."),
    INSTALLMENTS("Parcelas: de 1 a $MAX_INSTALLMENTS, só em compra no cartão."),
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

    val installments = transaction.installments
    val onCardPurchase = transaction.type == TransactionType.EXPENSE && transaction.cardId != null
    val installmentsOk = installments == 1 && transaction.paidInstallments == 0 ||
        onCardPurchase && installments in 2..MAX_INSTALLMENTS && transaction.paidInstallments in 0 until installments
    if (!installmentsOk) add(TransactionError.INSTALLMENTS)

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
