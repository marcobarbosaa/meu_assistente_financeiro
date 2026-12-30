package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Um vencimento de um compromisso. */
data class Occurrence(val commitment: Commitment, val due: LocalDate) {
    val month: YearMonth get() = YearMonth.from(due)
}

private fun Commitment.dueDates(until: LocalDate): Sequence<LocalDate> {
    // O fim vale pelo mês: o dia escolhido para o último não derruba o vencimento dele.
    val end = lastDue?.let { minOf(until, YearMonth.from(it).atEndOfMonth()) } ?: until
    // Sempre a partir do primeiro vencimento, para o dia 31 não virar 28 depois de fevereiro.
    val dates = if (monthly) generateSequence(0L) { it + 1 }.map { firstDue.plusMonths(it) } else sequenceOf(firstDue)
    return dates.takeWhile { it <= end }
}

/** Vencimentos ainda não resolvidos até [until], inclusive os atrasados. */
fun Ledger.pendingOccurrences(until: LocalDate): List<Occurrence> {
    // Também a conta única vale pelo mês: remarcada para outro, ela volta a ficar em aberto.
    val settled = settlements.map { it.commitmentId to it.month }.toSet()
    return commitments.flatMap { commitment ->
        commitment.dueDates(until)
            .map { Occurrence(commitment, it) }
            .filter { commitment.id to it.month !in settled }
            .toList()
    }.sortedWith(compareBy<Occurrence> { it.due }.thenBy { it.commitment.id })
}

private const val CANDIDATE_DAYS = 7L

/** Lançamentos que parecem ser o pagamento (ou recebimento) deste vencimento. */
fun Ledger.paymentCandidates(occurrence: Occurrence): List<Transaction> {
    val commitment = occurrence.commitment
    val type = when (commitment.kind) {
        CommitmentKind.PAYABLE -> TransactionType.EXPENSE
        CommitmentKind.RECEIVABLE -> TransactionType.INCOME
    }
    val used = settlements.mapNotNull { it.transactionId }.toSet()
    val expected = commitment.amount.cents
    // Valor variável aceita diferença de até 30%.
    val tolerance = if (commitment.estimated) expected * 3 / 10 else 0
    return transactions.filter {
        it.type == type && it.id !in used && abs(it.amount.cents - expected) <= tolerance &&
            abs(ChronoUnit.DAYS.between(occurrence.due, it.date)) <= CANDIDATE_DAYS
    }.sortedBy { abs(ChronoUnit.DAYS.between(occurrence.due, it.date)) }
}

/** Contas em aberto que têm um lançamento parecido ainda não ligado: provavelmente já pagas. */
fun Ledger.likelyPaid(until: LocalDate): List<Occurrence> = pendingOccurrences(until).filter {
    it.commitment.kind == CommitmentKind.PAYABLE && paymentCandidates(it).isNotEmpty()
}

/** O lançamento sugerido ao pagar um vencimento; a conta só vem preenchida quando é única. */
fun Ledger.settlementDraft(occurrence: Occurrence, today: LocalDate) = Transaction(
    type = when (occurrence.commitment.kind) {
        CommitmentKind.PAYABLE -> TransactionType.EXPENSE
        CommitmentKind.RECEIVABLE -> TransactionType.INCOME
    },
    amount = occurrence.commitment.amount,
    date = today,
    description = occurrence.commitment.description,
    accountId = accounts.singleOrNull()?.id,
)

enum class CommitmentError(val message: String) {
    DESCRIPTION("Informe um nome."),
    AMOUNT("Informe um valor entre R$ 0,01 e R$ 1 bilhão."),
    END("O último vencimento não pode ser antes do primeiro."),
}

fun Commitment.validate(): List<CommitmentError> = buildList {
    if (description.isBlank()) add(CommitmentError.DESCRIPTION)
    if (amount <= Money(0) || !amount.withinLimit) add(CommitmentError.AMOUNT)
    if (lastDue != null && lastDue < firstDue) add(CommitmentError.END)
}
