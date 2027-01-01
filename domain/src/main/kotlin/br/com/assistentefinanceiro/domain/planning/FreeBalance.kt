package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.ledger.balanceOf
import br.com.assistentefinanceiro.domain.ledger.installmentAmounts
import br.com.assistentefinanceiro.domain.ledger.invoiceMonthOf
import br.com.assistentefinanceiro.domain.ledger.invoicesOf
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

enum class Horizon(val label: String) {
    NEXT_PAYDAY("Até o próximo salário"),
    END_OF_MONTH("Até o fim do mês"),
    NEXT_30_DAYS("Próximos 30 dias"),
}

/** Último dia do período, inclusive. Sem dia de salário, vale o fim do mês. */
fun horizonEnd(horizon: Horizon, today: LocalDate, payday: Int?): LocalDate {
    val endOfMonth = YearMonth.from(today).atEndOfMonth()
    fun paydayIn(month: YearMonth, day: Int) = month.atDay(minOf(day, month.lengthOfMonth()))
    return when (horizon) {
        Horizon.END_OF_MONTH -> endOfMonth
        Horizon.NEXT_30_DAYS -> today.plusDays(29)
        Horizon.NEXT_PAYDAY -> if (payday == null) {
            endOfMonth
        } else {
            val month = YearMonth.from(today)
            val next = paydayIn(month, payday).takeIf { it > today } ?: paydayIn(month.plusMonths(1), payday)
            next.minusDays(1)
        }
    }
}

data class PlanningOptions(
    val horizon: Horizon = Horizon.NEXT_PAYDAY,
    val payday: Int? = null,
    /** Desligado por padrão: o número não depende de dinheiro que não entrou. */
    val includeReceivables: Boolean = false,
)

/** A conta aberta: cada parcela da subtração que leva ao saldo livre. */
data class FreeBalance(
    val end: LocalDate,
    val balance: Money,
    val invoices: Money,
    val commitments: Money,
    val scheduled: Money,
    val receivables: Money,
    /** Guardado para metas em contas que entram no saldo. */
    val reserved: Money,
    /** Parcelas em faturas depois do período: informadas, não subtraídas. */
    val laterInstallments: Money,
    val estimated: Boolean,
    val receivablesEstimated: Boolean,
) {
    val free: Money get() = balance - invoices - commitments - scheduled - reserved + receivables
}

private fun Iterable<Money>.total() = fold(Money(0), Money::plus)

private fun Ledger.freeAccounts() = accounts.filter { it.inFreeBalance }.map { it.id }.toSet()

fun Ledger.freeBalance(today: LocalDate, options: PlanningOptions): FreeBalance {
    val end = horizonEnd(options.horizon, today, options.payday)
    val free = freeAccounts()

    val (due, later) = cards.flatMap { card ->
        val open = card.invoiceMonthOf(today)
        invoicesOf(card.id, today).map { it to (it.month <= open || it.due <= end) }
    }.partition { it.second }

    val occurrences = pendingOccurrences(end)
    val (payable, receivable) = occurrences.partition { it.commitment.kind == CommitmentKind.PAYABLE }
    val future = transactions.filter { it.date > today && it.date <= end }

    // Pagamento de fatura agendado fica de fora: a fatura já é subtraída inteira.
    val scheduled = future.filter {
        it.accountId in free &&
            (it.type == TransactionType.EXPENSE || it.type == TransactionType.TRANSFER && it.toAccountId !in free)
    }.map { it.amount }.total()

    // Mas o que o agendamento passa das faturas conhecidas também sai da conta.
    val beyondInvoices = future
        .filter { it.type == TransactionType.CARD_PAYMENT && it.accountId in free }
        .groupBy { it.cardId }
        .map { (cardId, payments) ->
            val deducted = due.filter { it.first.cardId == cardId }.map { it.first.remaining }.total()
            maxOf(Money(0), payments.map { it.amount }.total() - deducted)
        }.total()

    // Recebimento atrasado, ou que parece já ter entrado, não é somado de novo.
    val expected = if (options.includeReceivables) {
        receivable.filter { it.due >= today && paymentCandidates(it).isEmpty() }
    } else {
        emptyList()
    }

    val owed = if (options.includeReceivables) {
        // O que já entrou, mas ainda não foi ligado à dívida, não é somado de novo.
        receivables.filter { it.due != null && it.due >= today && it.due <= end }
            .map { outstanding(it) - apparentlyReceived(it) }.total()
    } else {
        Money(0)
    }

    val incoming = future.filter {
        (it.type == TransactionType.INCOME || it.type == TransactionType.REFUND) && it.accountId in free ||
            it.type == TransactionType.TRANSFER && it.toAccountId in free && it.accountId !in free
    }.map { it.amount }.total()

    return FreeBalance(
        end = end,
        balance = free.map { balanceOf(it, today) }.total(),
        invoices = due.map { it.first.remaining }.total(),
        commitments = payable.map { it.amount }.total(),
        scheduled = scheduled + beyondInvoices,
        reserved = reservedForGoals(today),
        receivables = if (options.includeReceivables) {
            incoming + owed + expected.map { it.amount }.total()
        } else {
            Money(0)
        },
        laterInstallments = later.map { it.first.remaining }.total(),
        estimated = payable.any { it.estimated },
        receivablesEstimated = expected.any { it.estimated },
    )
}

data class DailyLimit(val days: Int, val perDay: Money, val spentToday: Money) {
    val left: Money get() = perDay - spentToday
}

/** Gasto de hoje que saiu do saldo livre e não era uma conta já prevista. */
private fun Ledger.spentToday(today: LocalDate): Money {
    val free = freeAccounts()
    val planned = usedTransactions()
    val spent = transactions.filter { it.date == today && it.id !in planned }.sumOf { item ->
        // No cartão, só a parcela que entra na fatura aberta pesa hoje.
        val weight = when {
            // Com parcelas já pagas, a próxima cai numa fatura adiante e não pesa agora.
            item.cardId != null && item.type == TransactionType.EXPENSE ->
                if (item.paidInstallments == 0) item.installmentAmounts().first().cents else 0
            item.accountId in free || item.cardId != null -> item.amount.cents
            else -> 0
        }
        when (item.type) {
            TransactionType.EXPENSE -> weight
            TransactionType.REFUND -> -weight
            else -> 0
        }
    }
    return Money(maxOf(0, spent))
}

/** O que está livre dividido pelos dias que faltam; o gasto de hoje consome a cota de hoje. */
fun Ledger.dailyLimit(today: LocalDate, free: FreeBalance): DailyLimit {
    val days = (ChronoUnit.DAYS.between(today, free.end) + 1).toInt()
    val spent = spentToday(today)
    val available = maxOf(0, (free.free + spent).cents)
    return DailyLimit(days, Money(available / days), spent)
}
