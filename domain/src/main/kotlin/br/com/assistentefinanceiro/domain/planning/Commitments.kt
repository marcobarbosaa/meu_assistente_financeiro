package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.CaptureRecord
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

/** Um vencimento de um compromisso, com o boleto do mês quando há um. */
data class Occurrence(val commitment: Commitment, val scheduled: LocalDate, val slip: BillSlip? = null) {
    val month: YearMonth get() = slip?.month ?: YearMonth.from(scheduled)
    val due: LocalDate get() = slip?.due ?: scheduled
    val amount: Money get() = slip?.amount ?: commitment.amount
    val estimated: Boolean get() = slip == null && commitment.estimated
}

/** Quanto o vencimento de um boleto pode se afastar da data prevista. */
private const val SLIP_MARGIN_MONTHS = 2L

private fun Commitment.dueDates(until: LocalDate): Sequence<LocalDate> {
    // O fim vale pelo mês: o dia escolhido para o último não derruba o vencimento dele.
    val end = lastDue?.let { minOf(until, YearMonth.from(it).atEndOfMonth()) } ?: until
    // Sempre a partir do primeiro vencimento, para o dia 31 não virar 28 depois de fevereiro.
    val dates = if (monthly) generateSequence(0L) { it + 1 }.map { firstDue.plusMonths(it) } else sequenceOf(firstDue)
    return dates.takeWhile { it <= end }
}

/** Se o mês está entre os vencimentos que a conta prevê. */
private fun Commitment.schedules(month: YearMonth): Boolean {
    val first = YearMonth.from(firstDue)
    if (!monthly) return month == first
    return month >= first && (lastDue == null || month <= YearMonth.from(lastDue))
}

/** Todos os vencimentos até [until], resolvidos ou não. Os de boleto cancelado ficam de fora. */
internal fun Ledger.occurrences(until: LocalDate): List<Occurrence> {
    val byMonth = slips.associateBy { it.commitmentId to it.month }
    return commitments.flatMap { commitment ->
        val scheduled = commitment.dueDates(until.plusMonths(SLIP_MARGIN_MONTHS))
            .map { Occurrence(commitment, it, byMonth[commitment.id to YearMonth.from(it)]) }
            .toList()
        // Um boleto que a edição da conta deixou fora do calendário previsto continua devido.
        val outside = slips
            .filter { it.commitmentId == commitment.id && !commitment.schedules(it.month) }
            .map { Occurrence(commitment, it.due, it) }
        (scheduled + outside).filter { it.due <= until && it.slip?.cancelled != true }
    }.sortedWith(compareBy<Occurrence> { it.due }.thenBy { it.commitment.id })
}

internal fun Ledger.isSettled(occurrence: Occurrence) = settlements.any {
    it.commitmentId == occurrence.commitment.id && it.month == occurrence.month
}

/** Vencimentos ainda não resolvidos até [until], inclusive os atrasados. */
fun Ledger.pendingOccurrences(until: LocalDate): List<Occurrence> {
    // Também a conta única vale pelo mês: remarcada para outro, ela volta a ficar em aberto.
    val settled = settlements.map { it.commitmentId to it.month }.toSet()
    return occurrences(until).filter { it.commitment.id to it.month !in settled }
}

/** O vencimento em aberto de um mês; o boleto pode vencer depois dele. */
fun Ledger.pendingOccurrence(commitmentId: Long, month: YearMonth): Occurrence? =
    pendingOccurrences(month.plusMonths(SLIP_MARGIN_MONTHS + 1).atEndOfMonth())
        .firstOrNull { it.commitment.id == commitmentId && it.month == month }

private const val CANDIDATE_DAYS = 7L
private const val SENT_DAYS = 2L

/** Lançamentos que parecem ser o pagamento (ou recebimento) deste vencimento. */
fun Ledger.paymentCandidates(occurrence: Occurrence): List<Transaction> {
    val commitment = occurrence.commitment
    val type = when (commitment.kind) {
        CommitmentKind.PAYABLE -> TransactionType.EXPENSE
        CommitmentKind.RECEIVABLE -> TransactionType.INCOME
    }
    val used = settlements.mapNotNull { it.transactionId }.toSet()
    val expected = occurrence.amount.cents
    // Valor variável aceita diferença de até 30%.
    val tolerance = if (occurrence.estimated) expected * 3 / 10 else 0
    return transactions.filter {
        it.type == type && it.id !in used && abs(it.amount.cents - expected) <= tolerance &&
            occurrence.couldBePaidOn(it.date)
    }.sortedBy { abs(ChronoUnit.DAYS.between(occurrence.due, it.date)) }
}

/** Perto do vencimento, ou logo depois de a linha ter sido levada ao banco. */
private fun Occurrence.couldBePaidOn(date: LocalDate): Boolean {
    val sent = slip?.sentOn
    return abs(ChronoUnit.DAYS.between(due, date)) <= CANDIDATE_DAYS ||
        sent != null && date >= sent && date <= sent.plusDays(SENT_DAYS)
}

/** A notificação de saída, ainda na revisão, que parece ser o pagamento. */
fun Ledger.capturedPayment(occurrence: Occurrence): CaptureRecord? = captures.firstOrNull {
    occurrence.commitment.kind == CommitmentKind.PAYABLE && it.pending && !it.onCard &&
        it.suggestedType == TransactionType.EXPENSE && it.amount == occurrence.amount &&
        occurrence.couldBePaidOn(it.date)
}

/** Contas em aberto que parecem já pagas: há lançamento ou notificação parecidos. */
fun Ledger.likelyPaid(until: LocalDate): List<Occurrence> = pendingOccurrences(until).filter {
    it.commitment.kind == CommitmentKind.PAYABLE &&
        (paymentCandidates(it).isNotEmpty() || capturedPayment(it) != null)
}

/** O lançamento sugerido ao pagar um vencimento; a conta só vem preenchida quando é única. */
fun Ledger.settlementDraft(occurrence: Occurrence, today: LocalDate) = Transaction(
    type = when (occurrence.commitment.kind) {
        CommitmentKind.PAYABLE -> TransactionType.EXPENSE
        CommitmentKind.RECEIVABLE -> TransactionType.INCOME
    },
    amount = occurrence.amount,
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
