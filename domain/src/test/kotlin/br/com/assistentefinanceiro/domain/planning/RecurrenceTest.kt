package br.com.assistentefinanceiro.domain.planning

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.model.Subscription
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

private fun charge(id: Long, month: Int, cents: Long = 3_990, text: String = "Streaming", card: Long? = 1) = expense(
    id = id, cents = cents, date = day(month, 3), description = text,
    accountId = if (card == null) 1 else null, cardId = card,
)

private val monthly = arrayOf(charge(1, 10), charge(2, 11), charge(3, 12, cents = 4_490))

/** Hoje é 15/12/2026. */
class RecurrenceTest {
    @Test
    fun `three monthly charges are suggested as recurring`() {
        val found = ledger(*monthly).recurrences(today).single()

        assertEquals("Streaming", found.name)
        assertNull(found.status)
        assertEquals(Money(4_490), found.monthly)
        assertEquals(Money(53_880), found.yearly)
        assertEquals(day(1, 3, 2027), found.next)
        assertEquals(Money(500), found.increase)
        assertTrue(found.onCard)
    }

    @Test
    fun `the same description written differently is the same service`() {
        val book = ledger(charge(1, 10, text = "STREAMING "), charge(2, 11), charge(3, 12, text = "streaming"))

        assertEquals(1, book.recurrences(today).size)
    }

    @Test
    fun `two charges, irregular dates or very different values are not suggested`() {
        assertTrue(ledger(charge(1, 11), charge(2, 12)).recurrences(today).isEmpty())
        assertTrue(ledger(charge(1, 7), charge(2, 11), charge(3, 12)).recurrences(today).isEmpty())
        assertTrue(ledger(charge(1, 10, 1_000), charge(2, 11, 9_000), charge(3, 12, 2_000)).recurrences(today).isEmpty())
    }

    @Test
    fun `a charge that stopped months ago is not suggested`() {
        assertTrue(ledger(charge(1, 6), charge(2, 7), charge(3, 8)).recurrences(today).isEmpty())
    }

    @Test
    fun `installments and payments of accounts already forecast are left out`() {
        val parcels = monthly.map { it.copy(installments = 3) }.toTypedArray()
        val forecast = ledger(*monthly).copy(
            commitments = listOf(Commitment(1, description = "Streaming", amount = Money(3_990), firstDue = day(10, 3))),
            settlements = listOf(Settlement(1, YearMonth.of(2026, 10), 1)),
        )

        assertTrue(ledger(*parcels).recurrences(today).isEmpty())
        assertTrue(forecast.recurrences(today).isEmpty())
    }

    @Test
    fun `the answer is remembered`() {
        fun book(status: SubscriptionStatus, vararg charges: br.com.assistentefinanceiro.domain.model.Transaction) =
            ledger(*charges).copy(subscriptions = listOf(Subscription("streaming", "Streaming", status)))

        assertTrue(book(SubscriptionStatus.IGNORED, *monthly).recurrences(today).isEmpty())
        val confirmed = book(SubscriptionStatus.ACTIVE, charge(1, 12)).recurrences(today).single()
        assertEquals(SubscriptionStatus.ACTIVE, confirmed.status)
        assertEquals(day(1, 3, 2027), confirmed.next)
        assertNull(book(SubscriptionStatus.CANCELLED, *monthly).recurrences(today).single().next)
    }

    @Test
    fun `only a charge taken from an account can become a forecast account`() {
        val debit = ledger(charge(1, 10, card = null), charge(2, 11, card = null), charge(3, 12, card = null))
        val commitment = debit.asCommitment(debit.recurrences(today).single())

        assertEquals("Streaming", commitment?.description)
        assertEquals(day(1, 3, 2027), commitment?.firstDue)
        assertEquals(true, commitment?.monthly)
        assertNull(ledger(*monthly).asCommitment(ledger(*monthly).recurrences(today).single()))
        val already = debit.copy(commitments = listOfNotNull(commitment))
        assertNull(already.asCommitment(already.recurrences(today).single()))
    }
}
