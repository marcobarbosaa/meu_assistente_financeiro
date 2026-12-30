package br.com.assistentefinanceiro.domain.model

import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.LocalDate

object LocalDateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}

/** Catálogo de instituições. Uma nova entra aqui e passa a valer em todo o app. */
enum class Institution(val id: String, val label: String) {
    INTER("inter", "Banco Inter"),
    NUBANK("nubank", "Nubank"),
    PICPAY("picpay", "PicPay"),
    OTHER("outra", "Outra");

    companion object {
        fun labelOf(id: String) = entries.firstOrNull { it.id == id }?.label ?: id
    }
}

@Serializable
data class Account(
    val id: Long = 0,
    val institutionId: String,
    val name: String,
    val openingBalance: Money,
)

@Serializable
data class Card(
    val id: Long = 0,
    val institutionId: String,
    val name: String,
    val limit: Money?,
    val closingDay: Int,
    val dueDay: Int,
)

@Serializable
data class Category(val id: Long = 0, val name: String)

enum class TransactionType(val label: String) {
    EXPENSE("Despesa"),
    INCOME("Receita"),
    REFUND("Estorno"),
    TRANSFER("Transferência"),
    CARD_PAYMENT("Pagamento de fatura"),
}

/** De onde o registro veio. Outras origens chegam com a captura e a importação. */
enum class Origin(val label: String) {
    MANUAL("Manual"),
    NOTIFICATION("Notificação"),
}

@Serializable
data class Split(val categoryId: Long?, val amount: Money)

/**
 * `accountId` é a conta de origem (ou de destino, numa receita). `toAccountId` só existe em
 * transferência. `cardId` é o cartão usado, ou o cartão pago em [TransactionType.CARD_PAYMENT].
 */
@Serializable
data class Transaction(
    val id: Long = 0,
    val type: TransactionType,
    val amount: Money,
    @Serializable(LocalDateSerializer::class) val date: LocalDate,
    val description: String,
    val accountId: Long? = null,
    val cardId: Long? = null,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val splits: List<Split> = emptyList(),
    val notes: String = "",
    val origin: Origin = Origin.MANUAL,
)

@Serializable
data class HistoryEntry(
    val transactionId: Long,
    val changedAt: Long,
    val field: String,
    val before: String,
    val after: String,
)

/**
 * O que chegou de uma notificação, antes de virar lançamento. Fica pendente enquanto não for
 * ignorado nem ligado a um lançamento.
 */
@Serializable
data class CaptureRecord(
    val id: Long = 0,
    val institutionId: String,
    val receivedAt: Long,
    /** Horário da própria notificação; não muda quando ela é atualizada. */
    val postedWhen: Long,
    @Serializable(LocalDateSerializer::class) val date: LocalDate,
    val text: String,
    val amount: Money,
    val suggestedType: TransactionType?,
    val onCard: Boolean,
    val ignored: Boolean = false,
    val transactionId: Long? = null,
    /** Identifica a notificação no Android; uma atualização mantém a mesma. */
    val key: String = "",
) {
    val pending: Boolean get() = !ignored && transactionId == null
}

/** Retrato dos dados do usuário; os cálculos são funções sobre ele. */
@Serializable
data class Ledger(
    val accounts: List<Account> = emptyList(),
    val cards: List<Card> = emptyList(),
    val categories: List<Category> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    val captures: List<CaptureRecord> = emptyList(),
)
