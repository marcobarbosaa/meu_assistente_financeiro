package br.com.assistentefinanceiro.domain.importing

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.ImportBatch
import br.com.assistentefinanceiro.domain.model.ImportItem
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

private fun day(day: Int, month: Int = 12) = LocalDate.of(2026, month, day)

private fun row(cents: Long, description: String = "Mercado", date: LocalDate = day(10), id: String? = null) =
    StatementRow(date, Money(cents), description, id)

private val account = ImportTarget(accountId = 1)
private val card = ImportTarget(cardId = 1)

private fun statement(vararg rows: StatementRow) = Statement(rows.toList())

/** Hoje é 15/12/2026; o cartão fecha dia 25 e vence dia 5. */
class PreviewTest {
    @Test
    fun `turns account rows into expenses, incomes and refunds`() {
        val rows = ledger().preview(statement(row(-1_000), row(5_000, "Salário"), row(700, "Estorno Loja")), account, today)

        assertEquals(
            listOf(TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.REFUND),
            rows.map { it.draft.type },
        )
        assertEquals(listOf(Money(1_000), Money(5_000), Money(700)), rows.map { it.draft.amount })
        assertTrue(rows.all { it.status == RowStatus.NEW && it.draft.accountId == 1L && it.draft.origin == Origin.IMPORT })
    }

    @Test
    fun `a bill payment in the account statement is not an expense`() {
        val book = ledger().copy(cards = ledger().cards.map { it.copy(institutionId = "inter") })

        val draft = book.preview(statement(row(-30_000, "Pagamento de fatura")), account, today).single().draft

        assertEquals(TransactionType.CARD_PAYMENT, draft.type)
        assertEquals(1L, draft.cardId)
    }

    @Test
    fun `a bill payment with no card to point to needs a decision`() {
        val row = ledger().preview(statement(row(-30_000, "Pagamento de fatura")), account, today).single()

        assertEquals(RowStatus.INCOMPLETE, row.status)
    }

    @Test
    fun `an existing entry is claimed by one row only`() {
        val book = ledger(expense(id = 7, cents = 1_000, date = day(9)))

        val rows = book.preview(statement(row(-1_000), row(-1_000)), account, today)

        assertEquals(listOf(RowStatus.PROBABLE_DUPLICATE, RowStatus.NEW), rows.map { it.status })
        assertEquals(7L, rows.first().match?.id)
    }

    @Test
    fun `the same file imported again is recognized, even with two equal rows`() {
        val file = statement(row(-1_000), row(-1_000))
        val keys = ledger().preview(file, account, today).map { it.key }
        val book = ledger(expense(id = 1, date = day(10)), expense(id = 2, date = day(10))).copy(
            imports = listOf(ImportBatch(id = 1, importedAt = 0, fileName = "a.csv", accountId = 1)),
            importItems = keys.mapIndexed { index, key -> ImportItem(1, index + 1L, key, created = true) },
        )

        assertEquals(2, keys.toSet().size)
        assertTrue(book.preview(file, account, today).all { it.status == RowStatus.ALREADY_IMPORTED })
    }

    @Test
    fun `the bank identifier wins over a changed description`() {
        val before = row(-1_000, "texto", id = "x")
        val key = ledger().preview(statement(before), account, today).single().key
        val book = ledger(expense(id = 1)).copy(
            imports = listOf(ImportBatch(id = 1, importedAt = 0, fileName = "a.ofx", accountId = 1)),
            importItems = listOf(ImportItem(1, 1, key, created = true)),
        )

        val row = book.preview(statement(before.copy(description = "outro texto")), account, today).single()

        assertEquals(RowStatus.ALREADY_IMPORTED, row.status)
    }

    @Test
    fun `offers to join the other side of an own transfer`() {
        val arrived = Transaction(
            id = 3, type = TransactionType.INCOME, amount = Money(2_000), date = day(10),
            description = "Pix", accountId = 2,
        )

        val row = ledger(arrived).preview(statement(row(-2_000, "Pix enviado")), account, today).single()

        assertEquals(RowStatus.OWN_TRANSFER, row.status)
        assertEquals(TransactionType.TRANSFER, row.draft.type)
        assertEquals(1L to 2L, row.draft.accountId to row.draft.toAccountId)
        assertEquals(3L, row.draft.id)
    }

    @Test
    fun `card rows become purchases and refunds, and the payment stays out`() {
        val rows = ledger().preview(
            statement(row(-5_000, "Loja"), row(500, "Estorno Loja"), row(10_000, "Pagamento recebido")),
            card,
            today,
        )

        assertEquals(listOf(TransactionType.EXPENSE, TransactionType.REFUND), rows.take(2).map { it.draft.type })
        assertEquals(RowStatus.BILL_PAYMENT, rows.last().status)
        assertFalse(rows.last().importable)
    }

    @Test
    fun `an installment of a purchase already recorded is not recorded again`() {
        // Compra de 3x em 10/10: a terceira parcela cai na fatura de dezembro.
        val purchase = expense(id = 4, cents = 30_000, date = day(10, 10), accountId = null, cardId = 1)
            .copy(installments = 3)

        val row = ledger(purchase)
            .preview(statement(row(-10_000, "Geladeira - Parcela 3/3", day(10))), card, today)
            .single()

        assertEquals(RowStatus.PROBABLE_DUPLICATE, row.status)
        assertEquals(4L, row.match?.id)
    }

    @Test
    fun `purchases of an overdue bill come unchecked unless its payment is known`() {
        val old = statement(row(-5_000, "Loja", day(10, 10)))

        assertEquals(RowStatus.OLD_INVOICE, ledger().preview(old, card, today).single().status)

        val paid = Transaction(
            id = 1, type = TransactionType.CARD_PAYMENT, amount = Money(5_000), date = day(5, 11),
            description = "", accountId = 1, cardId = 1,
        )
        assertEquals(RowStatus.NEW, ledger(paid).preview(old, card, today).single().status)
    }

    @Test
    fun `suggests the category last used for the same description`() {
        val book = ledger(expense(id = 1, date = day(1, 11), description = "PADARIA 123", categoryId = 2))

        val draft = book.preview(statement(row(-800, "Padaria 456")), account, today).single().draft

        assertEquals(2L, draft.categoryId)
    }

    @Test
    fun `the plan creates what was chosen and links what already existed`() {
        val book = ledger(expense(id = 7, cents = 1_000, date = day(9)))
        val rows = book.preview(statement(row(-1_000), row(-2_000)), account, today)

        val plan = planImport(rows, chosen = setOf(1))

        assertEquals(listOf(Money(2_000)), plan.create.map { it.second.amount })
        assertEquals(listOf(rows[0].key to 7L), plan.link)
        assertTrue(plan.convert.isEmpty())
    }

    @Test
    fun `tells how much the balance would change`() {
        val book = ledger()
        val rows = book.preview(statement(row(-1_000), row(5_000), row(-200, date = day(20))), account, today)

        // O que está agendado para depois de hoje não muda o saldo de hoje.
        assertEquals(Money(4_000), book.balanceChange(planImport(rows, setOf(0, 1, 2)), account, today))
    }
}
