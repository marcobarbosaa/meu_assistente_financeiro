package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import java.time.format.DateTimeFormatter

data class Change(val field: String, val before: String, val after: String)

private val DayFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")

fun Ledger.accountName(id: Long?) = accounts.firstOrNull { it.id == id }?.name ?: "—"

fun Ledger.cardName(id: Long?) = cards.firstOrNull { it.id == id }?.name ?: "—"

fun Ledger.categoryName(id: Long?) = categories.firstOrNull { it.id == id }?.name ?: "Sem categoria"

private fun Ledger.describe(item: Transaction): List<Pair<String, String>> = listOf(
    "Tipo" to item.type.label,
    "Valor" to item.amount.format(),
    "Data" to item.date.format(DayFormat),
    "Descrição" to item.description,
    "Conta" to accountName(item.accountId),
    "Cartão" to cardName(item.cardId),
    "Conta de destino" to accountName(item.toAccountId),
    "Categoria" to categoryName(item.categoryId),
    "Divisão" to item.splits.joinToString("; ") { "${categoryName(it.categoryId)} ${it.amount.format()}" },
    "Parcelas" to item.installments.toString(),
    "Parcelas já pagas" to item.paidInstallments.toString(),
    "Fatura paga" to (item.invoice?.toString() ?: ""),
    "Observações" to item.notes,
)

/** Campos alterados numa edição, já com os nomes que o usuário vê. */
fun Ledger.changesBetween(old: Transaction, new: Transaction): List<Change> =
    describe(old).zip(describe(new))
        .filter { (before, after) -> before.second != after.second }
        .map { (before, after) -> Change(before.first, before.second, after.second) }
