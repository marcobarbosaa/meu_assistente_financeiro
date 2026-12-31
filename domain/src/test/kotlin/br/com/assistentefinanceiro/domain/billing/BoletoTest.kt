package br.com.assistentefinanceiro.domain.billing

import br.com.assistentefinanceiro.domain.money.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

private val now = LocalDate.of(2026, 12, 30)

/** Exemplo do manual de cobrança do Santander (abril/2025). */
private const val BANK_LINE = "03399028270335666124357800201014820460000027371"
private const val BANK_BARCODE = "03398204600000273719028203356661245780020101"

private const val UTILITY_BARCODE = "83690000001234504812009741232201540982901086"
private const val UTILITY_LINE = "836900000016234504812004974123220150409829010860"

private fun read(input: String, today: LocalDate = now) = (readSlip(input, today) as SlipReading.Read).slip

private fun refusal(input: String) = (readSlip(input, now) as SlipReading.Rejected).error

class BoletoTest {
    @Test
    fun `check digits match the worked examples of the FEBRABAN layout`() {
        assertEquals(3, modulo10("01230067896"))
        assertEquals(0, modulo11("01230067896"))
        val general = "82210000215048200974123220154098290108605940".removeRange(3, 4)
        assertEquals(1, modulo10(general))
        assertEquals(0, modulo11("82200000215048200974123220154098290108605940".removeRange(3, 4)))
    }

    @Test
    fun `reads a bank line with its amount and due date`() {
        val slip = read("03399.02827 03356.661243 57800.201014 8 20460000027371")

        assertEquals(SlipKind.BANK, slip.kind)
        assertEquals(BANK_BARCODE, slip.barcode)
        assertEquals(BANK_LINE, slip.line)
        assertEquals("033", slip.bank)
        assertEquals(Money(27_371), slip.amount)
        assertEquals(LocalDate.of(2028, 1, 4), slip.due)
    }

    @Test
    fun `the barcode and the line give the same boleto`() {
        assertEquals(read(BANK_LINE), read(BANK_BARCODE))
        assertEquals(read(UTILITY_LINE), read(UTILITY_BARCODE))
    }

    @Test
    fun `the due factor restarted in 2025 and the nearest date wins`() {
        assertEquals(LocalDate.of(2003, 5, 15), read(BANK_LINE, LocalDate.of(2003, 5, 1)).due)
        assertEquals(LocalDate.of(2025, 2, 22), read("03399028270335666124357800201014110000000010000").due)
        assertEquals(LocalDate.of(2025, 2, 21), read("03399028270335666124357800201014599990000010000").due)
    }

    @Test
    fun `a boleto without factor or value leaves them unknown`() {
        val slip = read("03399028270335666124357800201014400000000000000")

        assertNull(slip.due)
        assertNull(slip.amount)
    }

    @Test
    fun `a value that is not in reais is not taken as the amount`() {
        assertNull(read("03309028260335666124357800201014120460000027371").amount)
    }

    @Test
    fun `reads a utility bill, which carries no due date`() {
        val slip = read(UTILITY_LINE)

        assertEquals(SlipKind.UTILITY, slip.kind)
        assertEquals(UTILITY_BARCODE, slip.barcode)
        assertEquals(Money(12_345), slip.amount)
        assertNull(slip.due)
        assertNull(slip.bank)
        assertEquals(Money(12_345), read("838000000017234504812006974123220158409829010865").amount)
    }

    @Test
    fun `a utility reference quantity is not an amount`() {
        assertNull(read("837700000016234504812004974123220150409829010860").amount)
    }

    @Test
    fun `a wrong digit is refused, in a field or in the general check`() {
        assertEquals(SlipError.CHECK_DIGIT, refusal(BANK_LINE.replaceRange(3, 4, "8")))
        // O quinto campo não tem dígito próprio: só o geral denuncia.
        assertEquals(SlipError.CHECK_DIGIT, refusal(BANK_LINE.dropLast(1) + "2"))
        assertEquals(SlipError.CHECK_DIGIT, refusal(UTILITY_BARCODE.dropLast(1) + "7"))
        assertEquals(SlipError.CHECK_DIGIT, refusal(UTILITY_LINE.replaceRange(11, 12, "0")))
    }

    @Test
    fun `refuses other lengths, letters and unknown formats`() {
        assertEquals(SlipError.LENGTH, refusal(""))
        assertEquals(SlipError.LENGTH, refusal(BANK_LINE.dropLast(1)))
        assertEquals(SlipError.FORMAT, refusal("boleto $BANK_LINE"))
        assertEquals(SlipError.UNSUPPORTED, refusal("82210000215048200974123220154098290108605940"))
    }

    @Test
    fun `the line is grouped the way it is printed`() {
        assertEquals("03399.02827 03356.661243 57800.201014 8 20460000027371", formatLine(BANK_LINE))
        assertEquals("83690000001-6 23450481200-4 97412322015-0 40982901086-0", formatLine(UTILITY_LINE))
    }
}
