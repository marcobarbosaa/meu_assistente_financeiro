package br.com.assistentefinanceiro.domain.importing

import br.com.assistentefinanceiro.domain.capture.normalize
import br.com.assistentefinanceiro.domain.money.Money
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.time.LocalDate

const val MAX_STATEMENT_BYTES = 5 * 1024 * 1024
const val MAX_STATEMENT_ROWS = 5_000
private const val MAX_DESCRIPTION = 200

/** Uma linha do arquivo, já normalizada: negativo sai, positivo entra. */
data class StatementRow(
    val date: LocalDate,
    val amount: Money,
    val description: String,
    /** Identificador dado pelo banco, quando há. */
    val externalId: String? = null,
)

data class Statement(
    val rows: List<StatementRow>,
    /** Linhas que não deu para ler; são contadas, nunca adivinhadas. */
    val rejected: Int = 0,
    val card: Boolean = false,
    /** Linhas de saldo, que não são movimentação. */
    val skipped: Int = 0,
) {
    /** Para o arquivo que traz o gasto como positivo. */
    fun inverted() = copy(rows = rows.map { it.copy(amount = -it.amount) })
}

/** "Saldo anterior", "S A L D O do dia": informam o saldo, não movem dinheiro. */
internal fun isBalanceLine(description: String) =
    normalize(description).filterNot { it.isWhitespace() }.startsWith("saldo")

enum class StatementProblem(val message: String) {
    UNKNOWN_FORMAT("Não reconheci o arquivo. Use um extrato OFX ou CSV."),
    NO_ROWS("Não encontrei lançamentos no arquivo."),
    TOO_LARGE("Arquivo grande demais. Exporte um período menor."),
    MULTIPLE_ACCOUNTS("O arquivo tem mais de uma conta. Exporte uma de cada vez."),
    FOREIGN_CURRENCY("O arquivo não está em reais."),
}

class StatementException(val problem: StatementProblem) : RuntimeException(problem.message)

/** O arquivo aberto: OFX já vem pronto; CSV ainda depende de dizer o que é cada coluna. */
sealed interface StatementFile {
    data class Ofx(val statement: Statement) : StatementFile

    data class Csv(val table: List<List<String>>, val guess: CsvMapping?) : StatementFile
}

fun openStatement(bytes: ByteArray): StatementFile {
    if (bytes.size > MAX_STATEMENT_BYTES) throw StatementException(StatementProblem.TOO_LARGE)
    val text = decodeText(bytes)
    if (text.contains("<OFX", ignoreCase = true)) return StatementFile.Ofx(parseOfx(text).checked())
    val table = parseTable(text)
    // Sem ao menos uma linha com três colunas não é uma tabela de lançamentos.
    if (table.none { it.size >= 3 }) throw StatementException(StatementProblem.UNKNOWN_FORMAT)
    if (table.size > MAX_STATEMENT_ROWS) throw StatementException(StatementProblem.TOO_LARGE)
    return StatementFile.Csv(table, guessMapping(table))
}

/** Lê sem perguntar nada; falha se as colunas de um CSV não puderem ser adivinhadas. */
fun readStatement(bytes: ByteArray): Statement = when (val file = openStatement(bytes)) {
    is StatementFile.Ofx -> file.statement
    is StatementFile.Csv -> readRows(
        file.table,
        file.guess?.takeIf { it.amount >= 0 } ?: throw StatementException(StatementProblem.UNKNOWN_FORMAT),
    ).checked()
}

private fun Statement.checked(): Statement {
    if (rows.isEmpty()) throw StatementException(StatementProblem.NO_ROWS)
    if (rows.size > MAX_STATEMENT_ROWS) throw StatementException(StatementProblem.TOO_LARGE)
    return this
}

/** UTF-8 quando é válido; senão Windows-1252, comum em extratos brasileiros. */
fun decodeText(bytes: ByteArray): String {
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        String(bytes, Charset.forName("windows-1252"))
    }
    return text.removePrefix("\uFEFF")
}

internal fun cleanDescription(text: String) = text.replace(Regex("""\s+"""), " ").trim().take(MAX_DESCRIPTION)

private val Brazilian = Regex("""(\d{1,3}(\.\d{3})+|\d+)(,\d{1,2})?""")
private val American = Regex("""(\d{1,3}(,\d{3})+|\d+)(\.\d{1,2})?""")

/** Valor com sinal, em qualquer das duas convenções decimais; o que for duvidoso é `null`. */
fun parseAmount(text: String): Money? {
    var value = text.replace("R$", "").replace('\u2212', '-').filterNot { it.isWhitespace() || it == '\u00a0' }
    // Sinal no fim, D/C ou parênteses, como alguns bancos escrevem.
    var negative = false
    val last = value.lastOrNull()?.uppercaseChar()
    if (value.length > 1 && (last == 'D' || last == 'C' || last == '-')) {
        negative = last != 'C'
        value = value.dropLast(1)
    } else if (value.startsWith('(') && value.endsWith(')')) {
        negative = true
        value = value.substring(1, value.length - 1)
    }
    if (value.startsWith('-')) negative = true
    if (value.startsWith('-') || value.startsWith('+')) value = value.substring(1)
    val plain = when {
        Brazilian.matches(value) -> value.replace(".", "").replace(',', '.')
        American.matches(value) -> value.replace(",", "")
        else -> return null
    }
    return toMoney(if (negative) "-$plain" else plain)
}

internal fun toMoney(plain: String): Money? = try {
    Money(BigDecimal(plain).movePointRight(2).longValueExact()).takeIf { it.withinLimit }
} catch (_: NumberFormatException) {
    null
} catch (_: ArithmeticException) {
    null
}
