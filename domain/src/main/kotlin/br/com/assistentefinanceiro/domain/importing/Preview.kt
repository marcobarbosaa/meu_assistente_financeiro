package br.com.assistentefinanceiro.domain.importing

import br.com.assistentefinanceiro.domain.capture.normalize
import br.com.assistentefinanceiro.domain.ledger.balanceOf
import br.com.assistentefinanceiro.domain.ledger.dueDateOf
import br.com.assistentefinanceiro.domain.ledger.installmentAmounts
import br.com.assistentefinanceiro.domain.ledger.invoiceMonthOf
import br.com.assistentefinanceiro.domain.ledger.lastClosedAt
import br.com.assistentefinanceiro.domain.ledger.suggestedInvoice
import br.com.assistentefinanceiro.domain.ledger.validate
import br.com.assistentefinanceiro.domain.planning.usedTransactions
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Retrato de um lançamento, guardado para a importação poder ser desfeita. */
fun encodeTransaction(transaction: Transaction): String = Json.encodeToString(Transaction.serializer(), transaction)

fun decodeTransaction(text: String): Transaction = Json.decodeFromString(Transaction.serializer(), text)

private const val MATCH_DAYS = 2L
private const val TRANSFER_DAYS = 1L

/** Para onde vai o arquivo: uma conta ou um cartão. */
data class ImportTarget(val accountId: Long? = null, val cardId: Long? = null)

enum class RowStatus(val label: String) {
    NEW("nova"),
    ALREADY_IMPORTED("já importada"),
    PROBABLE_DUPLICATE("parece já registrada"),
    OWN_TRANSFER("transferência entre suas contas"),
    CHECK("confira antes de marcar"),
    BILL_PAYMENT("pagamento de fatura, entra pelo extrato da conta"),
    OLD_INVOICE("fatura já vencida"),
    INCOMPLETE("falta informação, registre à mão"),
}

data class PreviewRow(
    val row: StatementRow,
    /** Identifica a linha para reconhecer a mesma num próximo arquivo. */
    val key: String,
    val draft: Transaction,
    val status: RowStatus,
    /** O lançamento que já existe, quando há um. */
    val match: Transaction? = null,
    /** Numa transferência sugerida, o lançamento simples, caso a sugestão esteja errada. */
    val separate: Transaction? = null,
) {
    val importable: Boolean
        get() = status != RowStatus.ALREADY_IMPORTED && status != RowStatus.BILL_PAYMENT && status != RowStatus.INCOMPLETE

    /** Só o que não tem dúvida vem marcado. */
    val chosenByDefault: Boolean get() = status == RowStatus.NEW

    /** Recusa a transferência sugerida: a linha é outra movimentação. */
    fun asSeparate(): PreviewRow =
        separate?.let { PreviewRow(row, key, it, RowStatus.NEW) } ?: this
}

data class ImportPlan(
    val create: List<Pair<String, Transaction>>,
    /** Linhas que são lançamentos já existentes. */
    val link: List<Pair<String, Long>>,
    /** Lançamentos existentes que passam a ser transferência. */
    val convert: List<Pair<String, Transaction>>,
)

private fun keysOf(rows: List<StatementRow>): List<String> {
    val seen = mutableMapOf<String, Int>()
    return rows.map { row ->
        // Há banco que repete o identificador em arquivos diferentes: data e valor vão junto.
        val base = row.externalId?.let { "id:$it|${row.date}|${row.amount.cents}" }
            ?: "row:${row.date}|${row.amount.cents}|${normalize(row.description)}"
        val count = seen.merge(base, 1, Int::plus) ?: 1
        if (count == 1) base else "$base#$count"
    }
}

/** A data guardada na chave de uma linha já importada. */
private fun dateIn(key: String) =
    if (key.startsWith("id:")) key.substringBeforeLast('|').substringAfterLast('|')
    else key.substringAfter(':').substringBefore('|')

/**
 * O lançamento já veio do mesmo tipo de exportação, mas de outro dia: é outra movimentação, mesmo
 * com o mesmo valor. Entre formatos diferentes a comparação continua valendo.
 */
private fun otherDay(keys: List<String>?, key: String) =
    keys.orEmpty().any { it.substringBefore(':') == key.substringBefore(':') && dateIn(it) != dateIn(key) }

private val NamedInstallment = Regex("""parc(?:ela)?\.?\s*(\d{1,2})\s*(?:/|de)\s*(\d{1,2})""")

// "2/3" solto só vale contra uma compra registrada em 3 vezes: pode ser uma data.
private val BareInstallment = Regex("""(?<![\d/])(\d{1,2})\s*/\s*(\d{1,2})(?![\d/])""")

private data class Installment(val number: Int, val count: Int, val named: Boolean)

private fun installmentOf(description: String): Installment? {
    val text = normalize(description)
    val named = NamedInstallment.find(text)
    val (number, count) = (named ?: BareInstallment.find(text))?.destructured ?: return null
    return Installment(number.toInt(), count.toInt(), named != null)
        .takeIf { it.number in 1..it.count && it.count > 1 }
}

private fun days(a: LocalDate, b: LocalDate) = abs(ChronoUnit.DAYS.between(a, b))

private fun words(text: String) = normalize(text).split(NotLetters).filter { it.isNotEmpty() }

private val NotLetters = Regex("[^a-z]+")

private data class Match(val row: Int, val entry: Transaction, val part: Int?, val distance: Long, val differs: Boolean)

private fun Ledger.sameMoney(item: Transaction, row: StatementRow, target: ImportTarget): Boolean {
    val value = Money(abs(row.amount.cents))
    val out = row.amount < Money(0)
    if (target.cardId != null) {
        val type = if (out) TransactionType.EXPENSE else TransactionType.REFUND
        return item.cardId == target.cardId && item.type == type && item.amount == value
    }
    val direction = if (out) {
        item.accountId == target.accountId &&
            item.type in listOf(TransactionType.EXPENSE, TransactionType.TRANSFER, TransactionType.CARD_PAYMENT)
    } else {
        item.accountId == target.accountId && item.type in listOf(TransactionType.INCOME, TransactionType.REFUND) ||
            item.toAccountId == target.accountId && item.type == TransactionType.TRANSFER
    }
    return direction && item.amount == value
}

/** A parcela "k/N" de uma compra que já está registrada inteira. */
private fun isInstallment(card: Card, purchase: Transaction, row: StatementRow, mark: Installment): Boolean {
    val index = mark.number - 1
    if (purchase.type != TransactionType.EXPENSE || purchase.cardId != card.id) return false
    if (purchase.installments != mark.count || row.amount > Money(0)) return false
    val sameValue = purchase.installmentAmounts()[index] == Money(abs(row.amount.cents))
    val sameBill = card.invoiceMonthOf(purchase.date).plusMonths(index.toLong()) == card.invoiceMonthOf(row.date)
    return sameValue && (sameBill || days(purchase.date, row.date) <= MATCH_DAYS)
}

/** Casa primeiro os pares mais próximos, para uma linha não tomar o lançamento de outra. */
private fun Ledger.matches(
    rows: List<StatementRow>,
    keys: List<String>,
    target: ImportTarget,
    skip: Set<Int>,
    taken: MutableSet<Long>,
    takenParts: MutableSet<Pair<Long, Int>>,
    tied: Map<Long, List<String>>,
): Map<Int, Transaction> {
    val card = cards.firstOrNull { it.id == target.cardId }
    val candidates = rows.indices.filter { it !in skip }.flatMap { index ->
        val row = rows[index]
        val mark = installmentOf(row.description)
        val wanted = words(row.description)
        transactions.mapNotNull { item ->
            val part = mark?.takeIf { card != null && item.installments == it.count }
            val differs = words(item.description) != wanted
            when {
                part != null && card != null ->
                    Match(index, item, part.number, 0, differs).takeIf { isInstallment(card, item, row, part) }
                card != null && mark?.named == true && item.installments > 1 -> null
                days(item.date, row.date) > MATCH_DAYS || otherDay(tied[item.id], keys[index]) -> null
                else -> Match(index, item, null, days(item.date, row.date), differs)
                    .takeIf { sameMoney(item, row, target) }
            }
        }
    }.sortedWith(compareBy<Match> { it.distance }.thenBy { it.differs }.thenBy { it.row }.thenBy { it.entry.id })

    val result = mutableMapOf<Int, Transaction>()
    for (match in candidates) {
        if (match.row in result) continue
        val free = if (match.part != null) {
            takenParts.add(match.entry.id to match.part)
        } else {
            taken.add(match.entry.id)
        }
        if (free) result[match.row] = match.entry
    }
    return result
}

private val Spaces = Regex(" +")

private fun label(text: String) = normalize(text).filter { it.isLetter() || it == ' ' }.replace(Spaces, " ").trim()

/** A categoria usada por último em cada descrição, sem contar números. */
private fun Ledger.categoriesByDescription(): Map<String, Long?> =
    transactions.filter { it.categoryId != null }
        .sortedWith(compareBy<Transaction> { it.date }.thenBy { it.id })
        .associate { label(it.description) to it.categoryId }
        .filterKeys { it.isNotEmpty() }

private val PaymentWords = setOf("pagamento", "pagto", "pgto")
private val BillWords = setOf("fatura", "fat")
private val RefundStems = listOf("estorn", "reembols", "cancel", "devol")

// Só com estas palavras, "pagamento de fatura" não tem como ser outra conta.
private val PlainBillWords = PaymentWords + BillWords +
    setOf("pag", "de", "da", "do", "em", "efetuado", "deb", "debito", "aut", "automatico", "credito", "conta", "cc")

private enum class BillPayment { NO, MAYBE, YES }

private fun isRefund(words: List<String>) = words.any { word -> RefundStems.any { word.startsWith(it) } }

private fun pays(words: List<String>) =
    words.any { it in PaymentWords || it == "pag" } ||
        words.any { it == "deb" || it == "debito" } && words.any { it == "aut" || it == "automatico" }

/** A linha do extrato da conta que quita o cartão. */
private fun Ledger.billPaymentIn(words: List<String>): BillPayment {
    if (isRefund(words) || "compra" in words) return BillPayment.NO
    val bill = words.any { it in BillWords }
    val card = "cartao" in words
    if (card && words.any { it in PaymentWords }) return BillPayment.YES
    if (!bill) return BillPayment.NO
    val named = cards.any { it.institutionId in words }
    return when {
        pays(words) && (card || named || words.all { it in PlainBillWords }) -> BillPayment.YES
        pays(words) || card -> BillPayment.MAYBE
        else -> BillPayment.NO
    }
}

private fun Ledger.draftOf(row: StatementRow, target: ImportTarget, categories: Map<String, Long?>): Transaction {
    val words = words(row.description)
    val out = row.amount < Money(0)
    val paysBill = out && target.accountId != null && billPaymentIn(words) == BillPayment.YES
    val type = when {
        paysBill -> TransactionType.CARD_PAYMENT
        out -> TransactionType.EXPENSE
        target.cardId != null || isRefund(words) -> TransactionType.REFUND
        else -> TransactionType.INCOME
    }
    val institution = accounts.firstOrNull { it.id == target.accountId }?.institutionId
    val paid = if (paysBill) cards.singleOrNull { it.institutionId == institution } else null
    return Transaction(
        type = type,
        amount = Money(abs(row.amount.cents)),
        date = row.date,
        description = row.description,
        accountId = target.accountId,
        cardId = if (paysBill) paid?.id else target.cardId,
        categoryId = if (paysBill) null else categories[label(row.description)],
        origin = Origin.IMPORT,
        invoice = paid?.let { suggestedInvoice(it, row.date) },
    )
}

/** A outra ponta, registrada como receita ou despesa em outra conta, já como transferência. */
private fun Ledger.transferFor(draft: Transaction, taken: Set<Long>): Transaction? {
    val wanted = when (draft.type) {
        TransactionType.EXPENSE -> TransactionType.INCOME
        TransactionType.INCOME -> TransactionType.EXPENSE
        else -> return null
    }
    val own = draft.accountId ?: return null
    val settled = usedTransactions()
    val other = transactions.filter {
        it.type == wanted && it.accountId != null && it.accountId != own && it.amount == draft.amount &&
            it.id !in taken && it.id !in settled && days(it.date, draft.date) <= TRANSFER_DAYS
    }.minByOrNull { days(it.date, draft.date) } ?: return null
    val outgoing = draft.type == TransactionType.EXPENSE
    return other.copy(
        type = TransactionType.TRANSFER,
        accountId = if (outgoing) own else other.accountId,
        toAccountId = if (outgoing) other.accountId else own,
        categoryId = null,
        splits = emptyList(),
    )
}

private fun Ledger.overdueAndUnpaid(cardId: Long, date: LocalDate, today: LocalDate): Boolean {
    val card = cards.firstOrNull { it.id == cardId } ?: return false
    val month = card.invoiceMonthOf(date)
    if (card.dueDateOf(month) >= today) return false
    return transactions.none {
        it.type == TransactionType.CARD_PAYMENT && it.cardId == cardId &&
            (it.invoice ?: card.lastClosedAt(it.date)) >= month
    }
}

/**
 * Há banco que data cada parcela no dia da compra. Ela vai para a fatura do arquivo quando
 * somar os meses das parcelas anteriores cai exatamente nela.
 */
private fun inBill(card: Card, row: StatementRow, bill: YearMonth?): LocalDate {
    val mark = installmentOf(row.description)?.takeIf { it.named && it.number > 1 } ?: return row.date
    if (bill == null || card.invoiceMonthOf(row.date) >= bill) return row.date
    val moved = row.date.plusMonths(mark.number - 1L)
    return if (card.invoiceMonthOf(moved) == bill) moved else row.date
}

/** O que cada linha do arquivo viraria, sem gravar nada. */
fun Ledger.preview(statement: Statement, target: ImportTarget, today: LocalDate): List<PreviewRow> {
    val rows = statement.rows
    val keys = keysOf(rows)
    val batches = imports.filter { it.accountId == target.accountId && it.cardId == target.cardId }.map { it.id }.toSet()
    val own = importItems.filter { it.batchId in batches }
    val byId = transactions.associateBy { it.id }
    val known = own.associate { it.key to it.transactionId }
    val imported = keys.map { key -> known[key]?.let(byId::get) }
    val card = cards.firstOrNull { it.id == target.cardId }

    // Cada lançamento existente casa com uma linha só; cada parcela de uma compra, também.
    val taken = mutableSetOf<Long>()
    val takenParts = mutableSetOf<Pair<Long, Int>>()
    imported.forEachIndexed { index, entry ->
        if (entry == null) return@forEachIndexed
        val mark = installmentOf(rows[index].description)
        if (mark != null && entry.installments == mark.count) takenParts.add(entry.id to mark.number)
        else taken.add(entry.id)
    }
    // Numa fatura, o pagamento não é lançamento dela e não casa com nada.
    val payments = rows.indices.filter { index ->
        val words = words(rows[index].description)
        card != null && rows[index].amount > Money(0) && !isRefund(words) && pays(words)
    }.toSet()
    val skip = payments + rows.indices.filter { imported[it] != null }
    val matched = matches(rows, keys, target, skip, taken, takenParts, own.groupBy({ it.transactionId }, { it.key }))

    val bill = card?.let { owner ->
        rows.filter { installmentOf(it.description) == null }.maxOfOrNull { owner.invoiceMonthOf(it.date) }
    }
    val categories = categoriesByDescription()

    return rows.mapIndexed { index, row ->
        val dated = if (card == null) row else row.copy(date = inBill(card, row, bill))
        val draft = draftOf(dated, target, categories)
        fun result(status: RowStatus, match: Transaction? = null) = PreviewRow(row, keys[index], draft, status, match)

        imported[index]?.let { return@mapIndexed result(RowStatus.ALREADY_IMPORTED, it) }
        if (index in payments) return@mapIndexed result(RowStatus.BILL_PAYMENT)
        matched[index]?.let { return@mapIndexed result(RowStatus.PROBABLE_DUPLICATE, it) }
        if (validate(draft).isNotEmpty()) return@mapIndexed result(RowStatus.INCOMPLETE)

        val words = words(row.description)
        val doubtful = if (card != null) {
            // Valor que abate a fatura sem dizer que é estorno pode ser pagamento ou sinal trocado.
            row.amount > Money(0) && !isRefund(words)
        } else {
            row.amount < Money(0) && billPaymentIn(words) == BillPayment.MAYBE
        }
        if (doubtful) return@mapIndexed result(RowStatus.CHECK)

        transferFor(draft, taken)?.let {
            taken += it.id
            return@mapIndexed PreviewRow(row, keys[index], it, RowStatus.OWN_TRANSFER, byId[it.id], separate = draft)
        }
        val old = card != null && overdueAndUnpaid(card.id, draft.date, today)
        result(if (old) RowStatus.OLD_INVOICE else RowStatus.NEW)
    }
}

/** [chosen] são as posições marcadas na prévia. */
fun planImport(rows: List<PreviewRow>, chosen: Set<Int>): ImportPlan {
    val marked = rows.filterIndexed { index, row -> index in chosen && row.importable }
    val (convert, create) = marked.partition { it.status == RowStatus.OWN_TRANSFER }
    val link = rows.filterIndexed { index, row -> index !in chosen && row.status == RowStatus.PROBABLE_DUPLICATE }
    return ImportPlan(
        create = create.map { it.key to it.draft },
        link = link.mapNotNull { row -> row.match?.let { row.key to it.id } },
        convert = convert.map { it.key to it.draft },
    )
}

/** Quanto o saldo de hoje da conta mudaria. Para cartão é sempre zero. */
fun Ledger.balanceChange(plan: ImportPlan, target: ImportTarget, today: LocalDate): Money {
    val account = target.accountId ?: return Money(0)
    val converted = plan.convert.associate { it.second.id to it.second }
    val after = transactions.map { converted[it.id] ?: it } + plan.create.map { it.second }
    return copy(transactions = after).balanceOf(account, today) - balanceOf(account, today)
}
