package br.com.assistentefinanceiro.domain.importing

import br.com.assistentefinanceiro.domain.capture.normalize
import br.com.assistentefinanceiro.domain.money.Money
import java.time.DateTimeException
import java.time.LocalDate
import kotlin.math.abs

/** O que é cada coluna; [invert] para faturas, em que a compra vem positiva. */
data class CsvMapping(
    val header: Int,
    val date: Int,
    val amount: Int,
    val description: Int,
    val id: Int? = null,
    val invert: Boolean = false,
    /** Coluna que diz D (débito) ou C (crédito), quando o valor não tem sinal. */
    val kind: Int? = null,
    /** Coluna de crédito, quando é separada; aí [amount] é a de débito. */
    val credit: Int? = null,
)

private fun delimiterOf(text: String): Char {
    val lines = text.lineSequence().take(30).toList()
    fun most(delimiter: Char) = lines.maxOfOrNull { line ->
        var quoted = false
        line.count {
            if (it == '"') quoted = !quoted
            !quoted && it == delimiter
        }
    } ?: 0
    return when {
        most(';') >= 2 -> ';'
        most('\t') >= 2 -> '\t'
        else -> ','
    }
}

/** Linhas e colunas, com aspas como no CSV usual. Linhas em branco ficam de fora. */
fun parseTable(text: String): List<List<String>> {
    val delimiter = delimiterOf(text)
    val table = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var index = 0

    fun endCell() {
        row.add(cell.toString().trim())
        cell.clear()
    }

    fun endRow() {
        endCell()
        if (row.any { it.isNotEmpty() }) table.add(row)
        row = mutableListOf()
    }

    while (index < text.length) {
        val char = text[index]
        when {
            quoted && char == '"' && text.getOrNull(index + 1) == '"' -> {
                cell.append('"')
                index++
            }
            char == '"' && (quoted || cell.isBlank()) -> {
                if (!quoted) cell.clear()
                quoted = !quoted
            }
            !quoted && char == delimiter -> endCell()
            !quoted && char == '\n' -> endRow()
            !quoted && char == '\r' -> Unit
            else -> cell.append(char)
        }
        index++
    }
    endRow()
    return table
}

private const val HEADER_SEARCH = 30
private val DescriptionNames = listOf("descri", "title", "estabelecimento", "historico", "memo", "lancamento")
private val KindNames = setOf("d/c", "c/d", "dc", "tipo", "natureza", "deb_cred", "debito/credito")
private val Debit = setOf("d", "debito")
private val Credit = setOf("c", "credito")

/** A única coluna de valor em reais; -1 quando há mais de uma e não dá para saber. */
private fun amountColumn(names: List<String>): Int? {
    val all = names.indices.filter { names[it].startsWith("valor") || names[it] == "amount" }
    if (all.size <= 1) return all.singleOrNull()
    val local = all.filterNot { column -> listOf("us$", "usd", "dolar").any { it in names[column] } }
    return local.singleOrNull() ?: local.singleOrNull { "r$" in names[it] } ?: -1
}

/** Procura a linha de cabeçalho, que em alguns bancos vem depois de um preâmbulo. */
fun guessMapping(table: List<List<String>>): CsvMapping? {
    table.take(HEADER_SEARCH).forEachIndexed { header, cells ->
        val names = cells.map { normalize(it).trim() }
        val date = names.indexOfFirst { it.startsWith("data") || it == "date" }
        if (date < 0) return@forEachIndexed
        val kind = names.indices.firstOrNull { column ->
            names[column] in KindNames && table.drop(header + 1)
                .mapNotNull { row -> row.getOrNull(column)?.let(::normalize)?.trim()?.takeIf { it.isNotEmpty() } }
                .let { values -> values.isNotEmpty() && values.all { it in Debit || it in Credit } }
        }
        val debit = names.indices.firstOrNull { it != kind && names[it].startsWith("debito") }
        val credit = names.indices.firstOrNull { it != kind && names[it].startsWith("credito") }
        val single = amountColumn(names)
        val separate = single == null && debit != null && credit != null
        val amount = single ?: debit?.takeIf { separate } ?: return@forEachIndexed
        val used = setOfNotNull(date, amount, kind, credit.takeIf { separate })
        val description = DescriptionNames.firstNotNullOfOrNull { wanted ->
            names.indices.firstOrNull { it !in used && wanted in names[it] }
        } ?: return@forEachIndexed
        val id = names.indexOfFirst { it == "identificador" || it == "fitid" || it == "id" }.takeIf { it >= 0 }
        // "date,title,amount" é a fatura do Nubank.
        val cardBill = names[description] == "title" && names.getOrNull(amount) == "amount"
        return CsvMapping(header, date, amount, description, id, cardBill, kind, credit.takeIf { separate })
    }
    return null
}

/** Sem cabeçalho reconhecido: a linha mais larga dá os nomes, ou -1 se ela já é um lançamento. */
fun fallbackHeader(table: List<List<String>>): Int {
    val first = table.take(HEADER_SEARCH)
    val width = first.maxOfOrNull { it.size } ?: return -1
    val header = first.indexOfFirst { it.size == width }
    val cells = first[header]
    return if (cells.any { parseDate(it) != null } && cells.any { parseAmount(it) != null }) -1 else header
}

private val DayFirst = Regex("""(\d{1,2})[/-](\d{1,2})[/-](\d{4}|\d{2})""")
private val YearFirst = Regex("""(\d{4})[/-](\d{2})[/-](\d{2})""")
private val Compact = Regex("""(20\d{2})(\d{2})(\d{2})""")

/** Aceita o dia antes do mês, como no Brasil, ou o ano primeiro. */
fun parseDate(text: String): LocalDate? {
    val value = text.trim().substringBefore(' ').substringBefore('T')
    val (year, month, day) = DayFirst.matchEntire(value)?.destructured?.let { (d, m, y) ->
        Triple(if (y.length == 2) 2000 + y.toInt() else y.toInt(), m.toInt(), d.toInt())
    } ?: (YearFirst.matchEntire(value) ?: Compact.matchEntire(value))?.destructured?.let { (y, m, d) ->
        Triple(y.toInt(), m.toInt(), d.toInt())
    } ?: return null
    return try {
        LocalDate.of(year, month, day)
    } catch (_: DateTimeException) {
        null
    }
}

private fun amountOf(cells: List<String>, mapping: CsvMapping): Money? {
    val first = cells.getOrNull(mapping.amount).orEmpty()
    if (mapping.credit != null) {
        val debit = parseAmount(first)?.takeIf { it != Money(0) }
        val credit = parseAmount(cells.getOrNull(mapping.credit).orEmpty())?.takeIf { it != Money(0) }
        return when {
            debit != null && credit == null -> Money(-abs(debit.cents))
            credit != null && debit == null -> Money(abs(credit.cents))
            else -> null
        }
    }
    val value = parseAmount(first) ?: return null
    val kind = mapping.kind ?: return value
    return when (normalize(cells.getOrNull(kind).orEmpty()).trim()) {
        in Debit -> Money(-abs(value.cents))
        in Credit -> Money(abs(value.cents))
        else -> null
    }
}

fun readRows(table: List<List<String>>, mapping: CsvMapping): Statement {
    var rejected = 0
    var skipped = 0
    val width = table.getOrNull(mapping.header)?.size
    val rows = table.drop(mapping.header + 1).mapNotNull { cells ->
        val description = cleanDescription(cells.getOrNull(mapping.description).orEmpty())
        if (isBalanceLine(description)) {
            skipped++
            return@mapNotNull null
        }
        val date = cells.getOrNull(mapping.date)?.let(::parseDate)
        val amount = amountOf(cells, mapping)
        // Mais colunas que o cabeçalho: uma vírgula decimal sem aspas partiu o valor.
        val broken = width != null && cells.drop(width).any { it.isNotEmpty() }
        if (date == null || amount == null || broken) {
            rejected++
            return@mapNotNull null
        }
        StatementRow(
            date = date,
            amount = if (mapping.invert) -amount else amount,
            description = description,
            externalId = mapping.id?.let { cells.getOrNull(it) }?.takeIf { it.isNotBlank() },
        )
    }
    return Statement(rows, rejected, card = mapping.invert, skipped = skipped)
}
