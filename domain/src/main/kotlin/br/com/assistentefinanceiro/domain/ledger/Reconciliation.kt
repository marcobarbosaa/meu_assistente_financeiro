package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.capture.normalize
import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import java.time.temporal.ChronoUnit
import kotlin.math.abs

private const val REPEAT_WINDOW = 2 * 60_000L
private const val TRANSFER_WINDOW = 10 * 60_000L
private const val MATCH_DAYS = 2L

/**
 * A mesma notificação atualizada, ou relida quando o serviço reconecta. Notificações diferentes
 * nunca se juntam, para duas compras iguais não virarem uma.
 */
fun isRepeat(record: CaptureRecord, existing: List<CaptureRecord>): Boolean = existing.any {
    it.institutionId == record.institutionId &&
        it.key == record.key &&
        it.text == record.text &&
        (it.postedWhen == record.postedWhen || abs(it.receivedAt - record.receivedAt) < REPEAT_WINDOW)
}

private fun Ledger.institutionsOf(transaction: Transaction): Set<String> = setOfNotNull(
    accounts.firstOrNull { it.id == transaction.accountId }?.institutionId,
    accounts.firstOrNull { it.id == transaction.toAccountId }?.institutionId,
    cards.firstOrNull { it.id == transaction.cardId }?.institutionId,
)

private fun compatible(suggested: TransactionType?, actual: TransactionType) = when (suggested) {
    null -> true
    actual -> true
    // Do lado da conta, o pagamento de fatura chega como saída.
    TransactionType.EXPENSE -> actual == TransactionType.TRANSFER || actual == TransactionType.CARD_PAYMENT
    // Uma das pontas de uma transferência própria chega como entrada, e o que devolveram, como estorno.
    TransactionType.INCOME -> actual == TransactionType.TRANSFER || actual == TransactionType.REFUND
    else -> false
}

/** Lançamentos já registrados que podem ser o mesmo dinheiro desta captura. */
fun Ledger.matchesFor(record: CaptureRecord): List<Transaction> {
    return transactions.filter {
        it.amount == record.amount &&
            abs(ChronoUnit.DAYS.between(it.date, record.date)) <= MATCH_DAYS &&
            compatible(record.suggestedType, it.type) &&
            record.institutionId in institutionsOf(it)
    }.sortedBy { abs(ChronoUnit.DAYS.between(it.date, record.date)) }
}

/** O lançamento já tem outra notificação deste banco: pode ser outra compra, ou a mesma de novo. */
fun Ledger.alreadyCaptured(transaction: Transaction, record: CaptureRecord): Boolean = captures.any {
    it.id != record.id && it.institutionId == record.institutionId && it.transactionId == transaction.id
}

private val Opposite = mapOf(
    TransactionType.EXPENSE to TransactionType.INCOME,
    TransactionType.INCOME to TransactionType.EXPENSE,
)

/** Saída num banco e entrada em outro, do mesmo valor, quase na mesma hora. */
fun Ledger.transferPartner(record: CaptureRecord): CaptureRecord? {
    val wanted = Opposite[record.suggestedType] ?: return null
    return captures.filter {
        it.pending &&
            it.id != record.id &&
            it.institutionId != record.institutionId &&
            it.suggestedType == wanted &&
            it.amount == record.amount &&
            abs(it.receivedAt - record.receivedAt) <= TRANSFER_WINDOW
    }.minByOrNull { abs(it.receivedAt - record.receivedAt) }
}

/** A outra ponta de uma transferência própria que já foi registrada como receita ou despesa. */
fun Ledger.counterpartFor(record: CaptureRecord): Transaction? {
    val wanted = Opposite[record.suggestedType] ?: return null
    // O que paga uma dívida de alguém não é ponta de transferência própria.
    val received = receivablePayments.mapNotNull { it.transactionId }.toSet()
    return transactions.filter { item ->
        val account = accounts.firstOrNull { it.id == item.accountId }
        item.type == wanted && item.id !in received &&
            item.amount == record.amount &&
            account != null &&
            account.institutionId != record.institutionId &&
            abs(ChronoUnit.DAYS.between(item.date, record.date)) <= 1
    }.minByOrNull { abs(ChronoUnit.DAYS.between(it.date, record.date)) }
}

/** `null` quando não dá para saber qual é a conta deste banco. */
fun Ledger.asTransfer(registered: Transaction, record: CaptureRecord): Transaction? {
    val own = onlyAccountOf(record.institutionId) ?: return null
    val arrived = record.suggestedType == TransactionType.INCOME
    return registered.copy(
        type = TransactionType.TRANSFER,
        accountId = if (arrived) registered.accountId else own,
        toAccountId = if (arrived) own else registered.accountId,
        cardId = null,
        categoryId = null,
        splits = emptyList(),
    )
}

private fun Ledger.onlyAccountOf(institution: String) =
    accounts.singleOrNull { it.institutionId == institution }?.id

private fun Ledger.onlyCardOf(institution: String) =
    cards.singleOrNull { it.institutionId == institution }?.id

/** Preenche o formulário só com o que não tem dúvida; o resto o usuário escolhe. */
fun Ledger.draftFor(record: CaptureRecord): Transaction {
    val type = record.suggestedType ?: TransactionType.EXPENSE
    val paysBill = type == TransactionType.CARD_PAYMENT
    val text = normalize(record.text)
    val fromAccount = when {
        paysBill || type == TransactionType.INCOME -> true
        record.onCard -> false
        // Com cartão no mesmo banco, só o texto dizendo débito ou Pix garante que saiu da conta.
        cards.any { it.institutionId == record.institutionId } ->
            listOf("debito", "pix", "transfer").any { it in text }
        else -> true
    }
    return Transaction(
        type = type,
        amount = record.amount,
        date = record.date,
        description = "",
        accountId = if (fromAccount) onlyAccountOf(record.institutionId) else null,
        cardId = if (record.onCard || paysBill) onlyCardOf(record.institutionId) else null,
        origin = Origin.NOTIFICATION,
    )
}

/** Junta as duas pontas num lançamento só, que não é receita nem despesa. */
fun Ledger.transferDraft(first: CaptureRecord, second: CaptureRecord): Transaction {
    val (outgoing, incoming) =
        if (first.suggestedType == TransactionType.EXPENSE) first to second else second to first
    return Transaction(
        type = TransactionType.TRANSFER,
        amount = outgoing.amount,
        date = outgoing.date,
        description = "",
        accountId = onlyAccountOf(outgoing.institutionId),
        toAccountId = onlyAccountOf(incoming.institutionId),
        origin = Origin.NOTIFICATION,
    )
}
