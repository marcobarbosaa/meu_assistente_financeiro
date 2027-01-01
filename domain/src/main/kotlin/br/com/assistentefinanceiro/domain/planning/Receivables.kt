package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.capture.normalize
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.ReceivableKind
import br.com.assistentefinanceiro.domain.model.ReceivablePayment
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate

enum class ReceivableStatus(val label: String) {
    PENDING("A receber"),
    PARTIAL("Recebido em parte"),
    OVERDUE("Atrasado"),
    RECEIVED("Recebido"),
    WRITTEN_OFF("Desistido"),
}

/** Ligado a um lançamento, o pagamento vale o que o lançamento diz hoje. */
fun Ledger.valueOf(payment: ReceivablePayment): Money =
    transactions.firstOrNull { it.id == payment.transactionId }?.amount ?: payment.amount

fun Ledger.dateOf(payment: ReceivablePayment): LocalDate =
    transactions.firstOrNull { it.id == payment.transactionId }?.date ?: payment.date

fun Ledger.paidOf(receivable: Receivable): Money =
    Money(receivablePayments.filter { it.receivableId == receivable.id }.sumOf { valueOf(it).cents })

fun Ledger.outstanding(receivable: Receivable): Money =
    if (receivable.writtenOff) Money(0) else maxOf(Money(0), receivable.amount - paidOf(receivable))

fun Ledger.statusOf(receivable: Receivable, today: LocalDate): ReceivableStatus = when {
    receivable.writtenOff -> ReceivableStatus.WRITTEN_OFF
    outstanding(receivable) == Money(0) -> ReceivableStatus.RECEIVED
    receivable.due != null && receivable.due < today -> ReceivableStatus.OVERDUE
    paidOf(receivable) > Money(0) -> ReceivableStatus.PARTIAL
    else -> ReceivableStatus.PENDING
}

/** Devolver dinheiro que saiu abate o gasto; só um pagamento esperado é receita. */
val ReceivableKind.receivedAs: TransactionType
    get() = when (this) {
        ReceivableKind.LOAN, ReceivableKind.REIMBURSEMENT, ReceivableKind.SPLIT -> TransactionType.REFUND
        ReceivableKind.EXPECTED, ReceivableKind.OTHER -> TransactionType.INCOME
    }

/** O lançamento sugerido ao receber; a conta só vem preenchida quando é única. */
fun Ledger.receivableDraft(receivable: Receivable, today: LocalDate): Transaction {
    val type = receivable.kind.receivedAs
    val origin = transactions.firstOrNull { it.id == receivable.transactionId }
    return Transaction(
        type = type,
        amount = outstanding(receivable),
        date = today,
        description = listOf(receivable.person, receivable.description).filter { it.isNotBlank() }.joinToString(", "),
        accountId = accounts.singleOrNull()?.id,
        categoryId = origin?.categoryId.takeIf { type == TransactionType.REFUND },
    )
}

/** Lançamentos que já pagam uma conta ou uma dívida: não servem para outra. */
fun Ledger.usedTransactions(): Set<Long> =
    (settlements.mapNotNull { it.transactionId } + receivablePayments.mapNotNull { it.transactionId }).toSet()

private const val CANDIDATES_SHOWN = 5

/**
 * Lançamentos que podem ser o pagamento, inteiro ou em parte; o de valor exato primeiro. O que
 * entrou como receita também serve a um empréstimo: ligado, vira estorno.
 */
fun Ledger.receiptCandidates(receivable: Receivable): List<Transaction> =
    candidatesFor(receivable).take(CANDIDATES_SHOWN)

private fun Ledger.candidatesFor(receivable: Receivable): List<Transaction> {
    val used = usedTransactions()
    val left = outstanding(receivable)
    val types = setOf(receivable.kind.receivedAs, TransactionType.INCOME)
    return transactions.filter {
        it.type in types && it.id !in used && it.amount <= left && it.date >= receivable.since
    }.sortedWith(compareBy<Transaction> { it.amount != left }.thenByDescending { it.date })
}

/**
 * Quanto do que falta parece já ter entrado sem ser ligado à dívida: o valor exato, ou partes que
 * são estorno ou citam quem deve.
 */
internal fun Ledger.apparentlyReceived(receivable: Receivable): Money {
    val left = outstanding(receivable)
    val candidates = candidatesFor(receivable)
    if (candidates.any { it.amount == left }) return left
    val person = Regex("(?<![a-z0-9])" + Regex.escape(normalize(receivable.person).trim()) + "(?![a-z0-9])")
    val parts = candidates.filter {
        it.accountId != null &&
            (it.type == TransactionType.REFUND || person.containsMatchIn(normalize(it.description)))
    }
    return minOf(left, Money(parts.sumOf { it.amount.cents }))
}

enum class ReceivableError(val message: String) {
    PERSON("Informe quem deve."),
    AMOUNT("Informe um valor entre R$ 0,01 e R$ 1 bilhão."),
    DUE("O prazo não pode ser antes do começo."),
    ABOVE("O valor passa do que falta receber."),
}

fun Receivable.validate(): List<ReceivableError> = buildList {
    if (person.isBlank()) add(ReceivableError.PERSON)
    if (amount <= Money(0) || !amount.withinLimit) add(ReceivableError.AMOUNT)
    if (due != null && due < since) add(ReceivableError.DUE)
}

fun Ledger.validatePayment(payment: ReceivablePayment): List<ReceivableError> = buildList {
    val receivable = receivables.firstOrNull { it.id == payment.receivableId }
    when {
        payment.amount <= Money(0) || !payment.amount.withinLimit -> add(ReceivableError.AMOUNT)
        receivable == null || payment.amount > outstanding(receivable) -> add(ReceivableError.ABOVE)
    }
}
