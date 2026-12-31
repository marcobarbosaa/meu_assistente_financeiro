package br.com.assistentefinanceiro.domain.billing

import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

enum class SlipKind(val label: String) {
    BANK("Boleto bancário"),
    UTILITY("Conta de consumo ou tributo"),
}

/** O que o código diz. Valor ou vencimento ausentes ficam nulos para o usuário informar. */
data class Slip(
    val kind: SlipKind,
    val barcode: String,
    val line: String,
    val amount: Money?,
    val due: LocalDate?,
    /** Código do banco, só no boleto bancário. */
    val bank: String?,
)

enum class SlipError(val message: String) {
    FORMAT("Use só os números do código."),
    LENGTH("A linha digitável tem 47 ou 48 números; o código de barras, 44."),
    CHECK_DIGIT("Um dígito verificador não confere. Revise os números."),
    UNSUPPORTED("Este código usa um formato que o app não reconhece."),
}

sealed interface SlipReading {
    data class Read(val slip: Slip) : SlipReading

    data class Rejected(val error: SlipError) : SlipReading
}

private const val BARCODE_LENGTH = 44
private const val BANK_LINE_LENGTH = 47
private const val UTILITY_LINE_LENGTH = 48
private const val UTILITY_PRODUCT = '8'

private class Refused(val error: SlipError) : Exception()

private fun check(condition: Boolean) {
    if (!condition) throw Refused(SlipError.CHECK_DIGIT)
}

/** Multiplicadores 2 e 1 a partir da direita, somando os algarismos de cada produto. */
internal fun modulo10(digits: String): Int {
    var sum = 0
    digits.reversed().forEachIndexed { index, char ->
        val product = char.digitToInt() * if (index % 2 == 0) 2 else 1
        sum += product / 10 + product % 10
    }
    return (10 - sum % 10) % 10
}

/** Soma com os pesos de 2 a 9 a partir da direita, comum aos dois módulos 11. */
private fun weighted(digits: String) =
    digits.reversed().foldIndexed(0) { index, sum, char -> sum + char.digitToInt() * (2 + index % 8) }

/** Módulo 11 da arrecadação: resto 0 ou 1 dá 0, resto 10 dá 1. */
internal fun modulo11(digits: String): Int {
    val remainder = weighted(digits) % 11
    return if (remainder < 2) 0 else 11 - remainder
}

/** Módulo 11 do boleto bancário: 0, 10 e 11 viram 1. */
private fun bankGeneralDigit(digits: String): Int {
    val digit = 11 - weighted(digits) % 11
    return if (digit == 10 || digit == 11) 1 else digit
}

private fun utilityModule(valueKind: Char): (String) -> Int = when (valueKind) {
    '6', '7' -> ::modulo10
    '8', '9' -> ::modulo11
    else -> throw Refused(SlipError.UNSUPPORTED)
}

private fun bankFields(barcode: String) = listOf(
    barcode.substring(0, 4) + barcode.substring(19, 24),
    barcode.substring(24, 34),
    barcode.substring(34, 44),
)

private fun lineOf(barcode: String): String = if (barcode.first() == UTILITY_PRODUCT) {
    val module = utilityModule(barcode[2])
    barcode.chunked(11).joinToString("") { it + module(it) }
} else {
    bankFields(barcode).joinToString("") { it + modulo10(it) } + barcode[4] + barcode.substring(5, 19)
}

private fun barcodeOfBankLine(line: String): String {
    val fields = listOf(line.substring(0, 9), line.substring(10, 20), line.substring(21, 31))
    check(fields.zip(listOf(9, 20, 31)).all { (field, at) -> modulo10(field) == line[at].digitToInt() })
    val (first, second, third) = fields
    return first.substring(0, 4) + line[32] + line.substring(33) + first.substring(4) + second + third
}

private fun barcodeOfUtilityLine(line: String): String {
    val module = utilityModule(line[2])
    return line.chunked(12).joinToString("") { field ->
        val content = field.dropLast(1)
        check(module(content) == field.last().digitToInt())
        content
    }
}

/**
 * O fator conta os dias desde 07/10/1997 e voltou a 1000 em 22/02/2025, a cada 9.000 dias. Vale a
 * data mais próxima de [today].
 */
private fun dueDate(factor: Int, today: LocalDate): LocalDate? {
    if (factor < 1000) return null
    val first = LocalDate.of(1997, 10, 7).plusDays(factor.toLong())
    return (0L..3L).map { first.plusDays(it * 9000) }.minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }
}

private fun money(cents: String) = Money(cents.toLong()).takeIf { it.cents > 0 && it.withinLimit }

private fun slipOf(barcode: String, today: LocalDate): Slip {
    val line = lineOf(barcode)
    if (barcode.first() == UTILITY_PRODUCT) {
        check(utilityModule(barcode[2])(barcode.removeRange(3, 4)) == barcode[3].digitToInt())
        // 6 e 8 são reais; 7 e 9 são quantidade de referência, que não é o valor a pagar.
        val amount = if (barcode[2] == '6' || barcode[2] == '8') money(barcode.substring(4, 15)) else null
        return Slip(SlipKind.UTILITY, barcode, line, amount, due = null, bank = null)
    }
    check(bankGeneralDigit(barcode.removeRange(4, 5)) == barcode[4].digitToInt())
    return Slip(
        kind = SlipKind.BANK,
        barcode = barcode,
        line = line,
        amount = if (barcode[3] == '9') money(barcode.substring(9, 19)) else null,
        due = dueDate(barcode.substring(5, 9).toInt(), today),
        bank = barcode.substring(0, 3),
    )
}

/**
 * Lê a linha digitável ou o código de barras e confere os dígitos verificadores. Isso só mostra que
 * os números foram copiados direito, não que o boleto é verdadeiro.
 */
fun readSlip(input: String, today: LocalDate): SlipReading {
    if (input.any { !(it in '0'..'9' || it.isWhitespace() || it == '.' || it == '-') }) {
        return SlipReading.Rejected(SlipError.FORMAT)
    }
    val digits = input.filter { it in '0'..'9' }
    return try {
        val utility = digits.startsWith(UTILITY_PRODUCT)
        val barcode = when {
            digits.length == BARCODE_LENGTH -> digits
            digits.length == UTILITY_LINE_LENGTH && utility -> barcodeOfUtilityLine(digits)
            digits.length == BANK_LINE_LENGTH && !utility -> barcodeOfBankLine(digits)
            else -> return SlipReading.Rejected(SlipError.LENGTH)
        }
        SlipReading.Read(slipOf(barcode, today))
    } catch (refused: Refused) {
        SlipReading.Rejected(refused.error)
    }
}

/** A linha agrupada como vem impressa, para conferir olho a olho. */
fun formatLine(line: String): String = when (line.length) {
    BANK_LINE_LENGTH -> listOf(
        line.substring(0, 5) + "." + line.substring(5, 10),
        line.substring(10, 15) + "." + line.substring(15, 21),
        line.substring(21, 26) + "." + line.substring(26, 32),
        line.substring(32, 33),
        line.substring(33),
    ).joinToString(" ")
    UTILITY_LINE_LENGTH -> line.chunked(12).joinToString(" ") { it.dropLast(1) + "-" + it.last() }
    else -> line
}

/** A linha digitável de um código de barras já conferido. */
fun lineFor(barcode: String): String = lineOf(barcode)
