package br.com.assistentefinanceiro.domain.money

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class MoneyTest {
    @Test
    fun `formats cents in Brazilian style`() {
        assertEquals("R$ 1.284,30", Money(128_430).format())
        assertEquals("R$ 0,05", Money(5).format())
        assertEquals("R$ 1.000.000,00", Money(100_000_000).format())
        assertEquals("\u2212R$ 1,00", Money(-100).format())
    }

    @Test
    fun `formats the smallest Long without overflowing`() {
        assertEquals("\u2212R$ 92.233.720.368.547.758,08", Money(Long.MIN_VALUE).format())
    }

    @Test
    fun `adds subtracts negates and compares exactly`() {
        assertEquals(Money(30), Money(10) + Money(20))
        assertEquals(Money(-10), Money(10) - Money(20))
        assertEquals(Money(-10), -Money(10))
        assertEquals(true, Money(10) < Money(20))
    }

    @Test
    fun `overflow fails instead of wrapping`() {
        assertThrows(ArithmeticException::class.java) { Money(Long.MAX_VALUE) + Money(1) }
        assertThrows(ArithmeticException::class.java) { Money(Long.MIN_VALUE) - Money(1) }
        assertThrows(ArithmeticException::class.java) { -Money(Long.MIN_VALUE) }
    }

    @Test
    fun `split keeps every cent with the remainder on the first parts`() {
        assertEquals(listOf(Money(34), Money(33), Money(33)), Money(100).split(3))
        assertEquals(listOf(Money(-34), Money(-33), Money(-33)), Money(-100).split(3))
        assertThrows(IllegalArgumentException::class.java) { Money(100).split(0) }
    }

    @Test
    fun `refuses amounts above the ceiling`() {
        assertEquals(Money(100_000_000_000), Money.parseBrl("1.000.000.000,00"))
        assertEquals(null, Money.parseBrl("1.000.000.000,01"))
        assertEquals(null, Money.parseBrl("-90000000000000000"))
    }

    @Test
    fun `parses Brazilian amounts`() {
        assertEquals(Money(128_430), Money.parseBrl("R$ 1.284,30"))
        assertEquals(Money(128_430), Money.parseBrl("1284,30"))
        assertEquals(Money(128_400), Money.parseBrl("1.284"))
        assertEquals(Money(150), Money.parseBrl("1,5"))
        assertEquals(Money(4_200), Money.parseBrl("R$\u00a042,00"))
        assertEquals(Money(-4_200), Money.parseBrl("-R$ 42,00"))
        assertEquals(Money(-4_200), Money.parseBrl("\u2212 R$ 42,00"))
    }

    @Test
    fun `refuses ambiguous or invalid text instead of guessing`() {
        listOf("", "R$", "1,234.56", "12,3,4", "1,234", "12.34", "1.2345", "abc", "10 reais", "--1", "999999999999999999999", "0.500", "0.125", "01.000")
            .forEach { assertNull(Money.parseBrl(it), it) }
    }
}
