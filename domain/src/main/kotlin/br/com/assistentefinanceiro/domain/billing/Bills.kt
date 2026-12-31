package br.com.assistentefinanceiro.domain.billing

import br.com.assistentefinanceiro.domain.ledger.Invoice
import br.com.assistentefinanceiro.domain.ledger.invoicesOf
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.Occurrence
import br.com.assistentefinanceiro.domain.planning.capturedPayment
import br.com.assistentefinanceiro.domain.planning.isSettled
import br.com.assistentefinanceiro.domain.planning.occurrences
import br.com.assistentefinanceiro.domain.planning.paymentCandidates
import br.com.assistentefinanceiro.domain.planning.pendingOccurrences
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private const val DUE_SOON_DAYS = 3L
private const val SIMILAR_DAYS = 20L
private const val INVOICE_DAYS = 5L
/** Depois disso sem evidência, o boleto volta a aparecer como pendente ou vencido. */
private const val CHECKING_DAYS = 3L

enum class BillStatus(val label: String) {
    PENDING("Pendente"),
    DUE_SOON("Próximo do vencimento"),
    OVERDUE("Vencido"),
    CHECKING("Pagamento em verificação"),
    LIKELY_PAID("Provavelmente pago"),
    PAID("Pago"),
    CANCELLED("Cancelado"),
}

/** Só o usuário marca como pago: evidência parecida vira "provavelmente". */
fun Ledger.statusOf(occurrence: Occurrence, today: LocalDate): BillStatus = when {
    occurrence.slip?.cancelled == true -> BillStatus.CANCELLED
    isSettled(occurrence) -> BillStatus.PAID
    paymentCandidates(occurrence).isNotEmpty() || capturedPayment(occurrence) != null -> BillStatus.LIKELY_PAID
    occurrence.slip?.sentOn?.let { today <= it.plusDays(CHECKING_DAYS) } == true -> BillStatus.CHECKING
    occurrence.due < today -> BillStatus.OVERDUE
    occurrence.due <= today.plusDays(DUE_SOON_DAYS) -> BillStatus.DUE_SOON
    else -> BillStatus.PENDING
}

enum class BillError(val message: String) {
    PAYEE("Informe quem recebe."),
    AMOUNT("Informe um valor entre R$ 0,01 e R$ 1 bilhão."),
    DUPLICATE("Este boleto já está cadastrado."),
    CANCELLED("Este boleto está cancelado. Reative na conta dele."),
    TAKEN("Esta conta já tem um boleto neste mês."),
    SETTLED("Esta conta já foi dada como paga neste mês."),
}

/** [commitment] é a conta que o boleto preenche; com id 0, ela ainda vai ser criada. */
fun Ledger.validateSlip(slip: BillSlip, commitment: Commitment): List<BillError> = buildList {
    if (commitment.description.isBlank()) add(BillError.PAYEE)
    if (slip.amount <= Money(0) || !slip.amount.withinLimit) add(BillError.AMOUNT)
    val same = slips.firstOrNull { it.barcode == slip.barcode }
    when {
        same != null -> add(if (same.cancelled) BillError.CANCELLED else BillError.DUPLICATE)
        commitment.id == 0L -> Unit
        slips.any { it.commitmentId == commitment.id && it.month == slip.month } -> add(BillError.TAKEN)
        settlements.any { it.commitmentId == commitment.id && it.month == slip.month } -> add(BillError.SETTLED)
    }
}

private fun Occurrence.near(date: LocalDate) = abs(ChronoUnit.DAYS.between(due, date)) <= SIMILAR_DAYS

/**
 * Contas previstas, ainda sem boleto e perto da data, que podem ser a mesma cobrança: ligar o boleto
 * a elas evita contar o mesmo dinheiro duas vezes. O valor não filtra, porque muda de mês a mês; a
 * de valor mais próximo vem primeiro.
 */
fun Ledger.similarTo(amount: Money, due: LocalDate): List<Occurrence> =
    pendingOccurrences(due.plusDays(SIMILAR_DAYS))
        .filter { it.commitment.kind == CommitmentKind.PAYABLE && it.slip == null && it.near(due) }
        .sortedWith(
            compareBy<Occurrence> { abs(it.amount.cents - amount.cents) }
                .thenBy { abs(ChronoUnit.DAYS.between(it.due, due)) },
        )

/** Contas de valor próximo já pagas perto da data: o boleto pode ser de algo resolvido. */
fun Ledger.paidSimilarTo(amount: Money, due: LocalDate): List<Occurrence> =
    occurrences(due.plusDays(SIMILAR_DAYS)).filter {
        it.commitment.kind == CommitmentKind.PAYABLE && it.near(due) && isSettled(it) &&
            abs(it.amount.cents - amount.cents) <= it.amount.cents * 3 / 10
    }

/** A fatura em aberto de mesmo valor e data: ela já entra no saldo livre sem boleto. */
fun Ledger.invoiceLike(amount: Money, due: LocalDate, today: LocalDate): Invoice? =
    cards.flatMap { invoicesOf(it.id, today) }.firstOrNull {
        it.remaining == amount && abs(ChronoUnit.DAYS.between(it.due, due)) <= INVOICE_DAYS
    }

fun BillSlip.monthOfDue(): YearMonth = YearMonth.from(due)
