package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Goal
import br.com.assistentefinanceiro.domain.model.GoalEntry
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.picpay
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private val trip = Goal(id = 1, name = "Viagem", target = Money(100_000))

private fun entry(id: Long, cents: Long, date: LocalDate = today, goal: Long = 1) = GoalEntry(id, goal, Money(cents), date)

private fun book(goal: Goal = trip, vararg entries: GoalEntry) =
    ledger().copy(goals = listOf(goal), goalEntries = entries.toList())

/** Hoje é 15/12/2026. */
class GoalTest {
    @Test
    fun `saved is contributions less withdrawals up to today`() {
        val book = book(trip, entry(1, 40_000), entry(2, -15_000), entry(3, 9_000, today.plusDays(1)))

        val progress = book.goalProgress(trip, today)

        assertEquals(Money(25_000), progress.saved)
        assertEquals(Money(75_000), progress.remaining)
        assertEquals(25, progress.percent)
    }

    @Test
    fun `forecast uses the planned contribution, or the pace of the last three months`() {
        val planned = trip.copy(monthly = Money(30_000))
        assertEquals(YearMonth.of(2027, 3), book(planned, entry(1, 25_000)).goalProgress(planned, today).forecast)

        val paced = book(trip, entry(1, 15_000, today.minusDays(60)), entry(2, 15_000, today.minusDays(5)))
        // 30.000 em três meses: faltam 70.000 a 10.000 por mês.
        assertEquals(YearMonth.of(2027, 7), paced.goalProgress(trip, today).forecast)

        assertNull(book().goalProgress(trip, today).forecast)
    }

    @Test
    fun `tells how much per month reaches the deadline`() {
        val dated = trip.copy(deadline = LocalDate.of(2027, 4, 1))

        assertEquals(Money(25_000), book(dated).goalProgress(dated, today).neededPerMonth)
        val late = trip.copy(deadline = today.minusDays(1))
        assertNull(book(late).goalProgress(late, today).neededPerMonth)
    }

    @Test
    fun `reserved money leaves the free balance unless it is already outside it`() {
        val kept = Goal(id = 2, name = "Reserva", target = Money(100_000), accountId = 2)
        val book = ledger().copy(
            accounts = listOf(br.com.assistentefinanceiro.domain.inter, picpay.copy(inFreeBalance = false)),
            goals = listOf(trip, kept),
            goalEntries = listOf(entry(1, 20_000), entry(2, 50_000, goal = 2)),
        )

        val free = book.freeBalance(today, PlanningOptions())

        assertEquals(Money(20_000), free.reserved)
        assertEquals(Money(80_000), free.free)
    }

    @Test
    fun `refuses an incomplete goal and a withdrawal larger than what is saved`() {
        assertEquals(
            listOf(GoalError.NAME, GoalError.TARGET, GoalError.MONTHLY),
            Goal(name = " ", target = Money(0), monthly = Money(0)).validate(),
        )
        val book = book(trip, entry(1, 1_000))

        assertEquals(listOf(GoalError.OVERDRAWN), book.validateEntry(entry(0, -1_001)))
        assertEquals(listOf(GoalError.AMOUNT), book.validateEntry(entry(0, 0)))
        assertEquals(emptyList<GoalError>(), book.validateEntry(entry(0, -1_000)))
    }
}
