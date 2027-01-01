package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.model.Budget
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth

private const val NEAR_PERCENT = 80
/** Antes disso o ritmo do mês diz pouco: um gasto só viraria uma projeção enorme. */
private const val PROJECTION_DAY = 7
private const val HISTORY_MONTHS = 6L

enum class BudgetStatus(val label: String) {
    WITHIN("dentro do limite"),
    NEAR("perto do limite"),
    OVER("estourado"),
}

/** Um orçamento num mês. `categoryId` nulo é o geral. */
data class BudgetUsage(
    val categoryId: Long?,
    val planned: Money,
    val used: Money,
    /** Estimativa para o fim do mês; só no mês corrente, depois dos primeiros dias. */
    val projected: Money?,
    val recurring: Boolean,
) {
    val remaining: Money get() = planned - used
    val percent: Int get() = (maxOf(0, used.cents) * 100 / planned.cents).toInt()
    val status: BudgetStatus
        get() = when {
            used > planned -> BudgetStatus.OVER
            used.cents * 100 >= planned.cents * NEAR_PERCENT -> BudgetStatus.NEAR
            else -> BudgetStatus.WITHIN
        }
}

/** O orçamento que vale no mês: o do próprio mês ou o último repetido antes dele. */
fun Ledger.budgetFor(categoryId: Long?, month: YearMonth): Budget? {
    val own = budgets.filter { it.categoryId == categoryId }
    val found = own.firstOrNull { it.month == month }
        ?: own.filter { it.recurring && it.month < month }.maxByOrNull { it.month }
    // Valor zero encerra a repetição sem apagar os meses anteriores.
    return found?.takeIf { it.amount > Money(0) }
}

fun Ledger.budgetName(categoryId: Long?): String = if (categoryId == null) {
    "Geral"
} else {
    categories.firstOrNull { it.id == categoryId }?.name ?: "Categoria excluída"
}

/** Quanto o lançamento gasta da categoria; estorno devolve. */
private fun Transaction.spending(category: Long?): Long {
    val sign = when (type) {
        TransactionType.EXPENSE -> 1
        TransactionType.REFUND -> -1
        else -> return 0
    }
    val cents = when {
        category == null -> amount.cents
        splits.isNotEmpty() -> splits.filter { it.categoryId == category }.sumOf { it.amount.cents }
        categoryId == category -> amount.cents
        else -> 0
    }
    return sign * cents
}

/** Divide a devolução como a compra que a originou, quando o lançamento não diz a categoria. */
private fun Transaction.inPartsOf(origin: Transaction?): Transaction {
    if (origin == null || categoryId != null || splits.isNotEmpty()) return this
    if (origin.splits.isEmpty()) return copy(categoryId = origin.categoryId)
    var left = amount.cents
    val parts = origin.splits.mapIndexed { index, part ->
        // A última parte leva o resto, para os centavos fecharem.
        val share = if (index == origin.splits.lastIndex) left else amount.cents * part.amount.cents / origin.amount.cents
        left -= share
        Split(part.categoryId, Money(share))
    }
    return copy(splits = parts)
}

/** O que conta no orçamento do mês: devolução de dívida de mês anterior não abate o gasto deste. */
private fun Ledger.budgetEntries(month: YearMonth): List<Transaction> {
    val debts = receivables.associateBy { it.id }
    val repaid = receivablePayments.mapNotNull { payment ->
        val id = payment.transactionId ?: return@mapNotNull null
        debts[payment.receivableId]?.let { id to it }
    }.toMap()
    return transactions.filter { YearMonth.from(it.date) == month }.mapNotNull { entry ->
        val debt = repaid[entry.id]
        when {
            debt == null || entry.type != TransactionType.REFUND -> entry
            YearMonth.from(debt.since) < month -> null
            else -> entry.inPartsOf(transactions.firstOrNull { it.id == debt.transactionId })
        }
    }
}

/**
 * Contas pagas, agendamentos e parcelados entram como estão; o restante segue o ritmo do mês. No
 * geral somam ainda as contas do mês que não foram pagas.
 */
private fun Ledger.projection(categoryId: Long?, month: YearMonth, today: LocalDate): Money? {
    if (month != YearMonth.from(today) || today.dayOfMonth < PROJECTION_DAY) return null
    val (done, ahead) = budgetEntries(month).partition { it.date <= today }
    val pending = pendingOccurrences(month.atEndOfMonth()).filter { it.commitment.kind == CommitmentKind.PAYABLE }
    // Conta paga e ainda não ligada, dívida recebida, estorno e parcelado não se repetem no ritmo do mês.
    val planned = usedTransactions() + pending.mapNotNull { paymentCandidates(it).firstOrNull()?.id }
    val (fixed, variable) = done.partition {
        it.id in planned || it.installments > 1 || it.type == TransactionType.REFUND
    }
    var total = (fixed + ahead).sumOf { it.spending(categoryId) } +
        variable.sumOf { it.spending(categoryId) } * month.lengthOfMonth() / today.dayOfMonth
    if (categoryId == null) {
        total += pending
            .filter { YearMonth.from(it.due) == month && paymentCandidates(it).isEmpty() }
            .sumOf { it.amount.cents }
    }
    return Money(total)
}

private fun Ledger.usageOf(budget: Budget, month: YearMonth, today: LocalDate) = BudgetUsage(
    categoryId = budget.categoryId,
    planned = budget.amount,
    used = Money(
        budgetEntries(month).filter { it.date <= today }.sumOf { it.spending(budget.categoryId) },
    ),
    projected = projection(budget.categoryId, month, today),
    recurring = budget.recurring,
)

/** Os orçamentos do mês: o geral primeiro, depois as categorias por nome. */
fun Ledger.budgetUsage(month: YearMonth, today: LocalDate): List<BudgetUsage> =
    budgets.map { it.categoryId }.distinct()
        .sortedWith(compareBy<Long?> { it != null }.thenBy { budgetName(it).lowercase() })
        .mapNotNull { id -> budgetFor(id, month)?.let { usageOf(it, month, today) } }

/** Os meses anteriores a [month] que tinham este orçamento, do mais antigo ao mais novo. */
fun Ledger.budgetHistory(categoryId: Long?, month: YearMonth, today: LocalDate): List<Pair<YearMonth, BudgetUsage>> =
    (HISTORY_MONTHS downTo 1).map { month.minusMonths(it) }
        .mapNotNull { past -> budgetFor(categoryId, past)?.let { past to usageOf(it, past, today) } }

enum class BudgetError(val message: String) {
    AMOUNT("Informe um valor entre R$ 0,01 e R$ 1 bilhão."),
}

fun Budget.validate(): List<BudgetError> = buildList {
    if (amount < Money(0) || !amount.withinLimit) add(BudgetError.AMOUNT)
}
