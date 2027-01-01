package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.model.Goal
import br.com.assistentefinanceiro.domain.model.GoalEntry
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

private const val PACE_DAYS = 90L
private const val PACE_MONTHS = 3

data class GoalProgress(
    val saved: Money,
    val remaining: Money,
    val percent: Int,
    /** Quando deve completar; `null` se já completou ou se não há ritmo para estimar. */
    val forecast: YearMonth?,
    /** Quanto guardar por mês para chegar no prazo. */
    val neededPerMonth: Money?,
)

private fun divideUp(value: Long, by: Long) = (value + by - 1) / by

private fun Ledger.savedFor(goalId: Long, today: LocalDate) =
    goalEntries.filter { it.goalId == goalId && it.date <= today }.sumOf { it.amount.cents }

fun Ledger.goalProgress(goal: Goal, today: LocalDate): GoalProgress {
    val saved = savedFor(goal.id, today)
    val remaining = maxOf(0, goal.target.cents - saved)
    val recent = goalEntries.filter { it.goalId == goal.id && it.date <= today && it.date > today.minusDays(PACE_DAYS) }
    // Aportes de um mês só não mostram ritmo: um valor avulso viraria uma data inventada.
    val paced = recent.filter { it.amount > Money(0) }.map { YearMonth.from(it.date) }.distinct().size >= 2
    val rate = goal.monthly?.cents ?: if (paced) recent.sumOf { it.amount.cents } / PACE_MONTHS else 0
    val month = YearMonth.from(today)
    return GoalProgress(
        saved = Money(saved),
        remaining = Money(remaining),
        percent = (maxOf(0, saved) * 100 / goal.target.cents.coerceAtLeast(1)).toInt(),
        forecast = if (remaining > 0 && rate > 0) month.plusMonths(divideUp(remaining, rate)) else null,
        neededPerMonth = goal.deadline?.takeIf { remaining > 0 && it >= today }?.let {
            val left = ChronoUnit.MONTHS.between(month, YearMonth.from(it)).coerceAtLeast(1)
            Money(divideUp(remaining, left))
        },
    )
}

/** O que está reservado em contas que entram no saldo livre e, por isso, sai dele. */
fun Ledger.reservedForGoals(today: LocalDate): Money {
    val outside = accounts.filterNot { it.inFreeBalance }.map { it.id }.toSet()
    return Money(goals.filter { it.accountId !in outside }.sumOf { maxOf(0, savedFor(it.id, today)) })
}

enum class GoalError(val message: String) {
    NAME("Informe um nome."),
    TARGET("Informe o valor desejado."),
    MONTHLY("A contribuição mensal precisa ser maior que zero."),
    AMOUNT("Informe um valor diferente de zero."),
    OVERDRAWN("A retirada é maior do que o guardado."),
}

fun Goal.validate(): List<GoalError> = buildList {
    if (name.isBlank()) add(GoalError.NAME)
    if (target <= Money(0) || !target.withinLimit) add(GoalError.TARGET)
    if (monthly != null && (monthly <= Money(0) || !monthly.withinLimit)) add(GoalError.MONTHLY)
}

fun Ledger.validateEntry(entry: GoalEntry): List<GoalError> = buildList {
    val before = goalEntries.filter { it.goalId == entry.goalId && it.id != entry.id }.sumOf { it.amount.cents }
    when {
        entry.amount == Money(0) || !entry.amount.withinLimit -> add(GoalError.AMOUNT)
        before + entry.amount.cents < 0 -> add(GoalError.OVERDRAWN)
    }
}
