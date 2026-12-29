package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.text.Normalizer
import java.time.LocalDate

data class TransactionFilter(
    val text: String = "",
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val institutionId: String? = null,
    val categoryId: Long? = null,
    val cardId: Long? = null,
    val type: TransactionType? = null,
)

private val Marks = Regex("\\p{Mn}+")

private fun String.folded() = Normalizer.normalize(this, Normalizer.Form.NFD).replace(Marks, "").lowercase()

/** Mais recentes primeiro. */
fun Ledger.search(filter: TransactionFilter): List<Transaction> {
    val text = filter.text.trim().folded()
    val amount = Money.parseBrl(filter.text)
    val accountIds = accounts.filter { it.institutionId == filter.institutionId }.map { it.id }.toSet()
    val cardIds = cards.filter { it.institutionId == filter.institutionId }.map { it.id }.toSet()

    return transactions.filter { item ->
        (text.isEmpty() || text in item.description.folded() || text in item.notes.folded() || item.amount == amount) &&
            (filter.from == null || item.date >= filter.from) &&
            (filter.to == null || item.date <= filter.to) &&
            (filter.institutionId == null ||
                item.accountId in accountIds || item.toAccountId in accountIds || item.cardId in cardIds) &&
            (filter.categoryId == null ||
                item.categoryId == filter.categoryId || item.splits.any { it.categoryId == filter.categoryId }) &&
            (filter.cardId == null || item.cardId == filter.cardId) &&
            (filter.type == null || item.type == filter.type)
    }.sortedWith(compareByDescending<Transaction> { it.date }.thenByDescending { it.id })
}
