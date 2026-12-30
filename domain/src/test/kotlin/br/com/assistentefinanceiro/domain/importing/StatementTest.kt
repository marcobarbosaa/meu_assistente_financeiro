package br.com.assistentefinanceiro.domain.importing

import br.com.assistentefinanceiro.domain.money.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.LocalDate

private fun day(day: Int, month: Int = 12) = LocalDate.of(2026, month, day)

private const val SGML = """OFXHEADER:100
DATA:OFXSGML
ENCODING:USASCII
CHARSET:1252

<OFX><BANKMSGSRSV1><STMTTRNRS><STMTRS><BANKTRANLIST>
<STMTTRN>
<TRNTYPE>DEBIT
<DTPOSTED>20261210120000[-3:BRT]
<TRNAMT>-45.90
<FITID>abc-1
<MEMO>Padaria &amp; Café
</STMTTRN>
<STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20261211<TRNAMT>1500,00<FITID>abc-2<NAME>Salário</STMTTRN>
</BANKTRANLIST></STMTRS></STMTTRNRS></BANKMSGSRSV1></OFX>
"""

class StatementTest {
    @Test
    fun `reads OFX written as SGML`() {
        val statement = readStatement(SGML.toByteArray(charset("windows-1252")))

        assertEquals(
            listOf(
                StatementRow(day(10), Money(-4_590), "Padaria & Café", "abc-1"),
                StatementRow(day(11), Money(150_000), "Salário", "abc-2"),
            ),
            statement.rows,
        )
        assertEquals(false, statement.card)
    }

    @Test
    fun `reads OFX written as XML and recognizes a card statement`() {
        val xml = """<?xml version="1.0"?><OFX><CREDITCARDMSGSRSV1><CCSTMTRS><BANKTRANLIST><STMTTRN>
            <DTPOSTED>20261201</DTPOSTED><TRNAMT>-10.00</TRNAMT><FITID>z</FITID><MEMO>Loja</MEMO>
            </STMTTRN></BANKTRANLIST></CCSTMTRS></CREDITCARDMSGSRSV1></OFX>"""

        val statement = readStatement(xml.toByteArray())

        assertEquals(true, statement.card)
        assertEquals(listOf(StatementRow(day(1), Money(-1_000), "Loja", "z")), statement.rows)
    }

    @Test
    fun `counts OFX entries it cannot read instead of guessing`() {
        val broken = "<OFX><STMTTRN><DTPOSTED>2026<TRNAMT>-1.00</STMTTRN>" +
            "<STMTTRN><DTPOSTED>20261201<TRNAMT>abc</STMTTRN>" +
            "<STMTTRN><DTPOSTED>20261201<TRNAMT>-2.00</STMTTRN></OFX>"

        val statement = readStatement(broken.toByteArray())

        assertEquals(1, statement.rows.size)
        assertEquals(2, statement.rejected)
    }

    @Test
    fun `finds the columns of a CSV even after a preamble`() {
        val csv = "Extrato Conta Corrente\nConta;123\n\n" +
            "Data Lançamento;Histórico;Descrição;Valor;Saldo\n" +
            "10/12/2026;Pix enviado;\"Maria; aluguel\";-1.200,50;10,00\n"

        val table = parseTable(decodeText(csv.toByteArray()))
        val mapping = checkNotNull(guessMapping(table))

        assertEquals(
            listOf(StatementRow(day(10), Money(-120_050), "Maria; aluguel")),
            readRows(table, mapping).rows,
        )
    }

    @Test
    fun `reads an account CSV with identifiers`() {
        val csv = "Data,Valor,Identificador,Descrição\n11/12/2026,-23.45,id-9,Mercado\n"

        val statement = readStatement(csv.toByteArray())

        assertEquals(listOf(StatementRow(day(11), Money(-2_345), "Mercado", "id-9")), statement.rows)
    }

    @Test
    fun `a card bill CSV lists purchases as positive and is turned around`() {
        val csv = "date,title,amount\n2026-12-01,Loja,59.90\n2026-12-02,Pagamento recebido,-100\n"

        val statement = readStatement(csv.toByteArray())

        assertEquals(true, statement.card)
        assertEquals(listOf(Money(-5_990), Money(10_000)), statement.rows.map { it.amount })
    }

    @Test
    fun `reads amounts in either decimal convention and refuses doubtful ones`() {
        assertEquals(Money(123_456), parseAmount("R$ 1.234,56"))
        assertEquals(Money(123_456), parseAmount("1,234.56"))
        assertEquals(Money(-5_000), parseAmount("-50"))
        assertEquals(Money(-5_000), parseAmount("R$ -50,00"))
        assertEquals(Money(123_400), parseAmount("1.234"))
        assertEquals(Money(1_250), parseAmount("12.5"))
        assertEquals(Money(-700), parseAmount("\u22127,00"))
        assertNull(parseAmount("12,345.6.7"))
        assertNull(parseAmount("1,2345"))
        assertNull(parseAmount("abc"))
        assertNull(parseAmount(""))
    }

    @Test
    fun `refuses what is not a statement`() {
        val error = assertThrows(StatementException::class.java) { readStatement("uma carta".toByteArray()) }

        assertEquals(StatementProblem.UNKNOWN_FORMAT, error.problem)
        assertEquals(
            StatementProblem.NO_ROWS,
            assertThrows(StatementException::class.java) { readStatement("<OFX></OFX>".toByteArray()) }.problem,
        )
        assertEquals(
            StatementProblem.TOO_LARGE,
            assertThrows(StatementException::class.java) { readStatement(ByteArray(MAX_STATEMENT_BYTES + 1)) }.problem,
        )
    }
}
