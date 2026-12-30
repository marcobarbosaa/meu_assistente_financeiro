package br.com.assistentefinanceiro.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import br.com.assistentefinanceiro.domain.ledger.accountName
import br.com.assistentefinanceiro.domain.ledger.cardName
import br.com.assistentefinanceiro.domain.ledger.categoryName
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType

@Composable
fun TransactionRow(item: Transaction, ledger: Ledger, onClick: () -> Unit) {
    val where = when (item.type) {
        TransactionType.TRANSFER -> "${ledger.accountName(item.accountId)} → ${ledger.accountName(item.toAccountId)}"
        TransactionType.CARD_PAYMENT -> "${ledger.accountName(item.accountId)} → ${ledger.cardName(item.cardId)}"
        else -> {
            val category = if (item.splits.isEmpty()) ledger.categoryName(item.categoryId) else "Dividido"
            val source = item.cardId?.let(ledger::cardName) ?: ledger.accountName(item.accountId)
            val parts = if (item.installments > 1) ", ${item.installments}x" else ""
            "$category, $source$parts"
        }
    }
    val value = when (item.type) {
        TransactionType.EXPENSE -> (-item.amount).format()
        TransactionType.INCOME, TransactionType.REFUND -> "+" + item.amount.format()
        TransactionType.TRANSFER, TransactionType.CARD_PAYMENT -> item.amount.format()
    }
    ListRow(
        title = item.description.ifBlank { item.type.label },
        subtitle = "$where, ${item.origin.label.lowercase()}",
        value = value,
        valueColor = when (item.type) {
            TransactionType.INCOME, TransactionType.REFUND -> MaterialTheme.colorScheme.primary
            TransactionType.EXPENSE -> MaterialTheme.colorScheme.onBackground
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        onClick = onClick,
    )
}
