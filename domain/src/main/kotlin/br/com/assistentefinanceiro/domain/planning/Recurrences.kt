package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.capture.normalize
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private const val MIN_CHARGES = 3
private val MONTHLY_GAP = 25L..35L
/** Sem cobrança há mais que isso, a sugestão deixa de aparecer. */
private const val STALE_DAYS = 45L
/** Uma cobrança atrasada há até isso ainda é esperada. */
private const val LATE_DAYS = 15L
private const val SIMILAR_DAY_GAP = 5

data class Charge(val date: LocalDate, val amount: Money)

/** Uma cobrança que se repete todo mês. `status` nulo é só uma sugestão, à espera de resposta. */
data class Recurrence(
    val key: String,
    val name: String,
    val status: SubscriptionStatus?,
    val onCard: Boolean,
    /** Da mais antiga à mais nova. */
    val charges: List<Charge>,
    val next: LocalDate?,
) {
    val monthly: Money get() = charges.last().amount
    val yearly: Money get() = Money(Math.multiplyExact(monthly.cents, 12L))

    /** Quanto o valor mudou na última troca de preço; nulo se nunca mudou. */
    val increase: Money?
        get() = charges.map { it.amount }.lastOrNull { it != monthly }?.let { monthly - it }
}

private fun recurrenceKey(description: String) = normalize(description).trim().replace(Regex("\\s+"), " ")

/** A última sequência de cobranças mensais com valores próximos. */
private fun monthlyRun(charges: List<Transaction>): Int {
    var run = 1
    for (index in charges.lastIndex downTo 1) {
        val previous = charges[index - 1]
        val current = charges[index]
        val gap = ChronoUnit.DAYS.between(previous.date, current.date)
        val close = abs(current.amount.cents - previous.amount.cents) <= previous.amount.cents * 3 / 10
        if (gap !in MONTHLY_GAP || !close) break
        run++
    }
    return run
}

fun Ledger.recurrences(today: LocalDate): List<Recurrence> {
    // O pagamento de uma conta prevista já está no planejamento.
    val planned = settlements.mapNotNull { it.transactionId }.toSet()
    val groups = transactions
        .filter {
            it.type == TransactionType.EXPENSE && it.installments == 1 && it.date <= today && it.id !in planned
        }
        .groupBy { recurrenceKey(it.description) }
        .filterKeys { it.isNotEmpty() }
    val answers = subscriptions.associateBy { it.key }

    return groups.mapNotNull { (key, items) ->
        val charges = items.sortedBy { it.date }
        val answer = answers[key]
        val last = charges.last()
        val suggested = monthlyRun(charges) >= MIN_CHARGES &&
            ChronoUnit.DAYS.between(last.date, today) <= STALE_DAYS
        if (answer?.status == SubscriptionStatus.IGNORED || answer == null && !suggested) return@mapNotNull null
        val next = if (answer?.status == SubscriptionStatus.CANCELLED) {
            null
        } else {
            val from = today.minusDays(LATE_DAYS)
            generateSequence(1L) { it + 1 }.map { last.date.plusMonths(it) }.first { it >= from }
        }
        Recurrence(
            key = key,
            name = answer?.name ?: last.description.trim(),
            status = answer?.status,
            onCard = last.cardId != null,
            charges = charges.map { Charge(it.date, it.amount) },
            next = next,
        )
    }.sortedBy { it.name.lowercase() }
}

private fun Ledger.activeMonthly(on: LocalDate) = commitments.filter {
    it.kind == CommitmentKind.PAYABLE && it.monthly && (it.lastDue == null || it.lastDue >= on)
}

/** Uma conta prevista que pode ser esta cobrança com outro nome: valor e dia próximos. */
fun Ledger.similarAccount(recurrence: Recurrence, today: LocalDate): Commitment? {
    val next = recurrence.next ?: return null
    if (recurrence.onCard) return null
    return activeMonthly(today).firstOrNull {
        recurrenceKey(it.description) != recurrence.key &&
            abs(it.amount.cents - recurrence.monthly.cents) <= recurrence.monthly.cents / 10 &&
            abs(it.firstDue.dayOfMonth - next.dayOfMonth) <= SIMILAR_DAY_GAP
    }
}

/**
 * A conta prevista de uma cobrança em conta. No cartão não há: o valor já entra na fatura e seria
 * contado duas vezes.
 */
fun Ledger.asCommitment(recurrence: Recurrence): Commitment? {
    val next = recurrence.next ?: return null
    val exists = activeMonthly(next).any { recurrenceKey(it.description) == recurrence.key }
    if (recurrence.onCard || exists) return null
    return Commitment(
        description = recurrence.name,
        amount = recurrence.monthly,
        firstDue = next,
        monthly = true,
        estimated = recurrence.increase != null,
    )
}
