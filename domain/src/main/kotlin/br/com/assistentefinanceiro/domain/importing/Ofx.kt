package br.com.assistentefinanceiro.domain.importing

import br.com.assistentefinanceiro.domain.money.Money
import java.time.DateTimeException
import java.time.LocalDate

private val Entry = Regex(
    """<STMTTRN>(.*?)(?=</STMTTRN>|<STMTTRN>|</BANKTRANLIST>|$)""",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)

// Vale para o SGML do OFX 1, que não fecha as marcas, e para o XML do OFX 2.
private fun String.tag(name: String): String? =
    Regex("<$name>([^<\r\n]*)", RegexOption.IGNORE_CASE).find(this)?.groupValues?.get(1)
        ?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&quot;", "\"")?.replace("&apos;", "'")
        ?.replace("&amp;", "&")?.trim()?.takeIf { it.isNotEmpty() }

private fun ofxDate(text: String?): LocalDate? {
    val digits = text?.take(8)?.takeIf { it.length == 8 && it.all(Char::isDigit) } ?: return null
    return try {
        LocalDate.of(digits.take(4).toInt(), digits.substring(4, 6).toInt(), digits.substring(6).toInt())
    } catch (_: DateTimeException) {
        null
    }
}

private val Account = Regex("""<(CC)?STMTRS>""", RegexOption.IGNORE_CASE)

internal fun parseOfx(text: String): Statement {
    if (Account.findAll(text).count() > 1) throw StatementException(StatementProblem.MULTIPLE_ACCOUNTS)
    val currency = text.tag("CURDEF")
    if (currency != null && !currency.equals("BRL", ignoreCase = true)) {
        throw StatementException(StatementProblem.FOREIGN_CURRENCY)
    }

    var rejected = 0
    var skipped = 0
    val debits = mutableListOf<Boolean>()
    var rows = Entry.findAll(text).mapNotNull { match ->
        val block = match.groupValues[1]
        val description = cleanDescription(block.tag("MEMO") ?: block.tag("NAME") ?: "")
        if (isBalanceLine(description)) {
            skipped++
            return@mapNotNull null
        }
        val date = ofxDate(block.tag("DTPOSTED"))
        // No OFX não há separador de milhar: ponto ou vírgula é sempre o decimal.
        val amount = block.tag("TRNAMT")?.replace(',', '.')?.let(::toMoney)
        if (date == null || amount == null) {
            rejected++
            return@mapNotNull null
        }
        debits.add(block.tag("TRNTYPE").equals("DEBIT", ignoreCase = true))
        StatementRow(date, amount, description, block.tag("FITID"))
    }.toList()
    // Sem nenhum valor negativo o arquivo não traz sinal: o tipo DEBIT é o que diz que saiu.
    if (rows.none { it.amount < Money(0) }) {
        rows = rows.mapIndexed { index, row -> if (debits[index]) row.copy(amount = -row.amount) else row }
    }
    val card = text.contains("<CCSTMTRS", ignoreCase = true) || text.contains("<CREDITCARDMSGSRSV1", ignoreCase = true)
    return Statement(rows, rejected, card, skipped)
}
