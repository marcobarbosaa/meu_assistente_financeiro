package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.nubankCard
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

fun capture(
    id: Long = 1,
    institution: String = "inter",
    cents: Long = 1_000,
    type: TransactionType? = TransactionType.EXPENSE,
    receivedAt: Long = 1_000_000,
    postedWhen: Long = receivedAt,
    text: String = "Compra de R$ 10,00",
    onCard: Boolean = false,
    key: String = "k1",
) = CaptureRecord(
    id = id,
    institutionId = institution,
    receivedAt = receivedAt,
    postedWhen = postedWhen,
    date = today,
    text = text,
    amount = Money(cents),
    suggestedType = type,
    onCard = onCard,
    key = key,
)

class ReconciliationTest {
    @Test
    fun `an updated or re-read notification is a repeat`() {
        val saved = listOf(capture())

        // Relida na reconexão: mesma chave e mesmo horário.
        assertTrue(isRepeat(capture(id = 0, receivedAt = 9_000_000, postedWhen = 1_000_000), saved))
        // Atualizada logo depois: mesma chave.
        assertTrue(isRepeat(capture(id = 0, receivedAt = 1_090_000), saved))
        assertFalse(isRepeat(capture(id = 0, receivedAt = 1_200_000), saved))
        // Duas compras iguais, mesmo em segundos, chegam como notificações diferentes.
        assertFalse(isRepeat(capture(id = 0, receivedAt = 1_003_000, key = "k2"), saved))
        assertFalse(isRepeat(capture(id = 0, institution = "nubank"), saved))
        assertFalse(isRepeat(capture(id = 0, text = "Compra de R$ 11,00"), saved))
    }
    @Test
    fun `finds what was already registered`() {
        val manual = expense(id = 7, cents = 1_000, date = today.minusDays(2))
        val book = ledger(manual)

        assertEquals(listOf(manual), book.matchesFor(capture()))
        assertEquals(emptyList<Any>(), book.matchesFor(capture(cents = 1_001)))
        assertEquals(emptyList<Any>(), book.matchesFor(capture(institution = "picpay")))
        assertEquals(emptyList<Any>(), book.matchesFor(capture(type = TransactionType.INCOME)))
        assertEquals(listOf(manual), book.matchesFor(capture(type = null)))
        assertEquals(emptyList<Any>(), ledger(manual.copy(date = today.minusDays(3))).matchesFor(capture()))
    }

    @Test
    fun `a transaction already tied to a capture from that bank is offered with a warning`() {
        val manual = expense(id = 7)
        val book = ledger(manual).copy(captures = listOf(capture(id = 1).copy(transactionId = 7)))
        val second = capture(id = 2, receivedAt = 2_000_000, key = "k2")

        assertEquals(listOf(manual), book.matchesFor(second))
        assertTrue(book.alreadyCaptured(manual, second))
        assertFalse(ledger(manual).alreadyCaptured(manual, second))
    }

    @Test
    fun `the account side of a card bill payment matches the registered payment`() {
        val payment = expense(id = 7, cardId = 1).copy(type = TransactionType.CARD_PAYMENT, categoryId = null)

        assertEquals(listOf(payment), ledger(payment).matchesFor(capture()))
    }

    @Test
    fun `the other side registered earlier can become a transfer`() {
        val sent = expense(id = 7, categoryId = 1)
        val book = ledger(sent)
        val arrived = capture(id = 2, institution = "picpay", type = TransactionType.INCOME)

        assertEquals(sent, book.counterpartFor(arrived))
        val transfer = checkNotNull(book.asTransfer(sent, arrived))
        assertEquals(TransactionType.TRANSFER, transfer.type)
        assertEquals(7L, transfer.id)
        assertEquals(1L, transfer.accountId)
        assertEquals(2L, transfer.toAccountId)
        assertEquals(null, transfer.categoryId)
        assertEquals(emptyList<Any>(), book.validate(transfer))

        assertEquals(null, book.counterpartFor(capture(institution = "inter", type = TransactionType.INCOME)))
        assertEquals(null, ledger(sent.copy(date = today.minusDays(3))).counterpartFor(arrived))
        assertEquals(null, book.asTransfer(sent, arrived.copy(institutionId = "nubank")))
    }
    @Test
    fun `the other side of an own transfer is offered`() {
        val incoming = capture(id = 2, institution = "picpay", type = TransactionType.INCOME, receivedAt = 1_060_000)
        val outgoing = capture(id = 1)
        val book = ledger().copy(captures = listOf(outgoing, incoming))

        assertEquals(incoming, book.transferPartner(outgoing))
        assertEquals(outgoing, book.transferPartner(incoming))

        val late = incoming.copy(receivedAt = 1_000_000 + 11 * 60_000)
        assertEquals(null, ledger().copy(captures = listOf(outgoing, late)).transferPartner(outgoing))
        val ignored = incoming.copy(ignored = true)
        assertEquals(null, ledger().copy(captures = listOf(outgoing, ignored)).transferPartner(outgoing))
    }

    @Test
    fun `draft fills only what is certain`() {
        val book = ledger()

        val debit = book.draftFor(capture(text = "Compra no débito de R$ 10,00"))
        assertEquals(TransactionType.EXPENSE, debit.type)
        assertEquals(Money(1_000), debit.amount)
        assertEquals(1L, debit.accountId)
        assertEquals(null, debit.cardId)
        assertEquals(Origin.NOTIFICATION, debit.origin)
        assertEquals("", debit.description)

        val credit = book.draftFor(capture(institution = "nubank", onCard = true))
        assertEquals(null, credit.accountId)
        assertEquals(1L, credit.cardId)

        // "Cartão" sem dizer débito pode ser crédito: não escolhe a conta por conta própria.
        val withBoth = book.copy(cards = listOf(nubankCard.copy(institutionId = "inter")))
        val unclear = withBoth.draftFor(capture(text = "Compra de R$ 10,00 no cartão"))
        assertEquals(null, unclear.accountId)
        assertEquals(null, unclear.cardId)

        val unknownBank = book.draftFor(capture(institution = "nubank"))
        assertEquals(null, unknownBank.accountId)
        assertEquals(null, unknownBank.cardId)
    }

    @Test
    fun `draft of an own transfer goes from one bank to the other`() {
        val outgoing = capture(id = 1)
        val incoming = capture(id = 2, institution = "picpay", type = TransactionType.INCOME)
        val book = ledger().copy(captures = listOf(outgoing, incoming))

        val draft = book.transferDraft(incoming, outgoing)

        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(1L, draft.accountId)
        assertEquals(2L, draft.toAccountId)
        assertEquals(emptyList<Any>(), ledger().validate(draft))
    }
}
