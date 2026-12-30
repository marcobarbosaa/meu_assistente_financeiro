package br.com.assistentefinanceiro.domain.importing

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.ImportBatch
import br.com.assistentefinanceiro.domain.model.ImportItem
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

private fun day(day: Int, month: Int = 12) = LocalDate.of(2026, month, day)

private fun row(cents: Long, description: String = "Mercado", date: LocalDate = day(10), id: String? = null) =
    StatementRow(date, Money(cents), description, id)

private val account = ImportTarget(accountId = 1)
private val card = ImportTarget(cardId = 1)

private fun Ledger.see(target: ImportTarget, vararg rows: StatementRow) =
    preview(Statement(rows.toList()), target, today)

private fun sameBankCard() = ledger().copy(cards = ledger().cards.map { it.copy(institutionId = "inter") })

private fun Ledger.imported(target: ImportTarget, vararg entries: Pair<String, Long>) = copy(
    imports = listOf(ImportBatch(1, 0, "a.ofx", target.accountId, target.cardId)),
    importItems = entries.map { ImportItem(1, it.second, it.first, created = true) },
)

class DoubtfulRowsTest {
    @Test
    fun `only an explicit refund wording makes a positive card row a refund`() {
        val rows = ledger().see(
            card,
            row(300_000, "PGTO DEBITO CONTA 1234"),
            row(300_000, "PAGTO POR DEB EM C/C"),
            row(300_000, "PAG FATURA"),
            row(2_000, "Crédito loja"),
            row(500, "Cancelamento compra"),
        )

        assertEquals(
            listOf(RowStatus.BILL_PAYMENT, RowStatus.BILL_PAYMENT, RowStatus.BILL_PAYMENT, RowStatus.CHECK, RowStatus.NEW),
            rows.map { it.status },
        )
    }

    @Test
    fun `recognizes the usual wordings of a bill payment in the account statement`() {
        val words = listOf("PAGTO FATURA", "PGTO CARTAO CREDITO", "PAGAMENTO CARTAO DE CREDITO", "DEB AUT FAT CARTAO")

        for (text in words) {
            val draft = sameBankCard().see(account, row(-30_000, text)).single().draft
            assertEquals(TransactionType.CARD_PAYMENT, draft.type, text)
        }
    }

    @Test
    fun `a bill that may be of something else is left for the user to check`() {
        val result = sameBankCard().see(account, row(-30_000, "PAGAMENTO FATURA ENEL")).single()

        assertEquals(RowStatus.CHECK, result.status)
        assertEquals(TransactionType.EXPENSE, result.draft.type)
    }

    @Test
    fun `a purchase at a payment intermediary is not a bill payment`() {
        val result = sameBankCard().see(account, row(-3_000, "Compra cartão PAG*JOSE")).single()

        assertEquals(TransactionType.EXPENSE, result.draft.type)
        assertEquals(RowStatus.NEW, result.status)
    }

    @Test
    fun `an early bill payment points at the bill it pays`() {
        // O cartão fecha dia 25: em 10/12, sem fatura devendo, o pagamento é da que está aberta.
        val book = sameBankCard().copy(
            transactions = listOf(expense(id = 1, cents = 30_000, date = day(2), accountId = null, cardId = 1)),
        )

        val draft = book.see(account, row(-30_000, "Pagamento de fatura")).single().draft

        assertEquals(YearMonth.of(2026, 12), draft.invoice)
    }

    @Test
    fun `balance lines are not money that moved`() {
        val csv = "Data;Descrição;Valor\n01/12/2026;Saldo Anterior;1.234,56\n02/12/2026;S A L D O;1,00\n" +
            "03/12/2026;Mercado;-5,00\n"

        val statement = readStatement(csv.toByteArray())

        assertEquals(listOf("Mercado"), statement.rows.map { it.description })
        assertEquals(2, statement.skipped)
    }

    @Test
    fun `takes the sign from a debit or credit column`() {
        val csv = "Data;Histórico;Valor;D/C\n01/12/2026;Loja;10,00;D\n02/12/2026;Pix;20,00;C\n"

        assertEquals(listOf(Money(-1_000), Money(2_000)), readStatement(csv.toByteArray()).rows.map { it.amount })
    }

    @Test
    fun `reads debit and credit kept in separate columns`() {
        val csv = "Data;Histórico;Crédito;Débito;Saldo\n01/12/2026;Loja;;10,00;90,00\n02/12/2026;Pix;20,00;;110,00\n"

        assertEquals(listOf(Money(-1_000), Money(2_000)), readStatement(csv.toByteArray()).rows.map { it.amount })
    }

    @Test
    fun `an OFX that does not sign its debits is still read as money going out`() {
        val ofx = "<OFX><STMTTRN><TRNTYPE>DEBIT<DTPOSTED>20261201<TRNAMT>10.00</STMTTRN>" +
            "<STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20261201<TRNAMT>20.00</STMTTRN></OFX>"

        assertEquals(listOf(Money(-1_000), Money(2_000)), readStatement(ofx.toByteArray()).rows.map { it.amount })
    }

    @Test
    fun `the user can turn a file around`() {
        val turned = Statement(listOf(row(1_000))).inverted()

        assertEquals(Money(-1_000), turned.rows.single().amount)
    }

    @Test
    fun `refuses an OFX with more than one account or another currency`() {
        val entry = "<STMTTRN><DTPOSTED>20261201<TRNAMT>-1.00</STMTTRN>"
        fun problem(text: String) =
            assertThrows(StatementException::class.java) { readStatement(text.toByteArray()) }.problem

        assertEquals(
            StatementProblem.MULTIPLE_ACCOUNTS,
            problem("<OFX><STMTRS><CURDEF>BRL$entry</STMTRS><CCSTMTRS>$entry</CCSTMTRS></OFX>"),
        )
        assertEquals(StatementProblem.FOREIGN_CURRENCY, problem("<OFX><STMTRS><CURDEF>USD$entry</STMTRS></OFX>"))
    }

    @Test
    fun `a reused bank identifier does not hide a new transaction`() {
        val first = row(-1_000, id = "000000")
        val book = ledger(expense(id = 1, date = day(10))).let { book ->
            book.imported(account, book.see(account, first).single().key to 1L)
        }

        val next = book.see(account, row(-2_500, date = day(12), id = "000000")).single()

        assertEquals(RowStatus.NEW, next.status)
    }

    @Test
    fun `an entry already tied to another day of the same export is a different transaction`() {
        val january = row(-530, "Ônibus", day(30, 11))
        val book = ledger(expense(id = 1, cents = 530, date = day(30, 11))).let { book ->
            book.imported(account, book.see(account, january).single().key to 1L)
        }

        val next = book.see(account, row(-530, "Ônibus", day(1))).single()

        assertEquals(RowStatus.NEW, next.status)
    }

    @Test
    fun `the closest row claims the entry, whatever the order in the file`() {
        val book = ledger(expense(id = 1, cents = 5_000, date = day(12), description = "Mercado"))

        val rows = book.see(account, row(-5_000, "Farmácia", day(10)), row(-5_000, "Mercado", day(12)))

        assertEquals(listOf(RowStatus.NEW, RowStatus.PROBABLE_DUPLICATE), rows.map { it.status })
    }

    @Test
    fun `an own transfer can be refused and recorded on its own`() {
        val arrived = Transaction(
            id = 3, type = TransactionType.INCOME, amount = Money(2_000), date = day(10),
            description = "Venda", accountId = 2,
        )

        val result = ledger(arrived).see(account, row(-2_000, "Loja")).single().asSeparate()

        assertEquals(RowStatus.NEW, result.status)
        assertEquals(TransactionType.EXPENSE, result.draft.type)
        assertEquals(0L, result.draft.id)
        assertNull(result.match)
    }

    @Test
    fun `installments written short, two in one file, stay with their purchase`() {
        val purchase = expense(id = 4, cents = 30_000, date = day(10, 10), accountId = null, cardId = 1)
            .copy(installments = 3)

        val rows = ledger(purchase).see(
            card,
            row(-10_000, "Geladeira PARC 02/03", day(10, 11)),
            row(-10_000, "Geladeira 03/03", day(10)),
        )

        assertEquals(listOf(4L, 4L), rows.map { it.match?.id })
    }

    @Test
    fun `an installment dated at the purchase goes to the bill of the file`() {
        val rows = ledger().see(
            card,
            row(-10_000, "Sofá - Parcela 3/3", day(10, 10)),
            row(-1_000, "Padaria", day(10)),
        )

        assertEquals(day(10), rows.first().draft.date)
        assertEquals(RowStatus.NEW, rows.first().status)
    }

    @Test
    fun `a refund of an overdue bill comes unchecked with its purchases`() {
        val rows = ledger().see(card, row(-20_000, "Loja", day(10, 10)), row(20_000, "Estorno Loja", day(11, 10)))

        assertEquals(listOf(RowStatus.OLD_INVOICE, RowStatus.OLD_INVOICE), rows.map { it.status })
    }

    @Test
    fun `does not guess between several value columns`() {
        val both = guessMapping(parseTable("Data;Descrição;Valor (em US\$);Cotação (em R\$);Valor (em R\$)\n"))
        val unclear = guessMapping(parseTable("Data;Descrição;Valor bruto;Valor líquido\n"))

        assertEquals(4, both?.amount)
        assertEquals(-1, unclear?.amount)
    }

    @Test
    fun `a CSV without header keeps its first line`() {
        val table = parseTable("10/12/2026;PIX;-10,00\n11/12/2026;Loja;-5,00\n")

        assertEquals(-1, fallbackHeader(table))
        assertEquals(2, readRows(table, CsvMapping(fallbackHeader(table), 0, 2, 1)).rows.size)
    }

    @Test
    fun `a line with more cells than the header is not trusted`() {
        val statement = readStatement("data,lançamento,valor\n10/12/2026,Loja,12,90\n11/12/2026,Padaria,\"5,00\"\n".toByteArray())

        assertEquals(listOf(Money(500)), statement.rows.map { it.amount })
        assertEquals(1, statement.rejected)
    }

    @Test
    fun `reads the other usual ways of writing amounts and dates`() {
        assertEquals(Money(-10_000), parseAmount("100,00-"))
        assertEquals(Money(-10_000), parseAmount("100,00 D"))
        assertEquals(Money(10_000), parseAmount("100,00 C"))
        assertEquals(Money(-10_000), parseAmount("(100,00)"))
        assertEquals(day(5), parseDate("5/12/2026"))
        assertEquals(day(5), parseDate("20261205"))
    }
}
