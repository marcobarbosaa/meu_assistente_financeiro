package br.com.assistentefinanceiro.domain.model

import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.LocalDate
import java.time.YearMonth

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
    /** Desligado para dinheiro guardado, que não deve parecer disponível. */
    val inFreeBalance: Boolean = true,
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
    IMPORT("Importação"),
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
    /** Parcelas de uma compra no cartão. */
    val installments: Int = 1,
    /** Quantas já tinham sido pagas quando a compra foi registrada. */
    val paidInstallments: Int = 0,
    /** No pagamento de fatura: a última fatura que ele quita, identificada pelo mês de fechamento. */
    @Serializable(YearMonthSerializer::class) val invoice: YearMonth? = null,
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

object YearMonthSerializer : KSerializer<YearMonth> {
    override val descriptor = PrimitiveSerialDescriptor("YearMonth", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: YearMonth) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): YearMonth = YearMonth.parse(decoder.decodeString())
}

enum class CommitmentKind(val label: String) {
    PAYABLE("A pagar"),
    RECEIVABLE("A receber"),
}

/** Conta a pagar ou recebimento previsto, uma vez ou todo mês. */
@Serializable
data class Commitment(
    val id: Long = 0,
    val kind: CommitmentKind = CommitmentKind.PAYABLE,
    val description: String,
    val amount: Money,
    @Serializable(LocalDateSerializer::class) val firstDue: LocalDate,
    val monthly: Boolean = false,
    @Serializable(LocalDateSerializer::class) val lastDue: LocalDate? = null,
    /** O valor varia; totais que o incluem são estimativas. */
    val estimated: Boolean = false,
)

/** Um mês de um compromisso já resolvido, com ou sem lançamento ligado. */
@Serializable
data class Settlement(
    val commitmentId: Long,
    @Serializable(YearMonthSerializer::class) val month: YearMonth,
    val transactionId: Long? = null,
)

/**
 * O boleto de um mês de uma conta a pagar. O valor e o vencimento dele substituem os previstos,
 * para o mesmo compromisso não contar duas vezes.
 */
@Serializable
data class BillSlip(
    val commitmentId: Long,
    @Serializable(YearMonthSerializer::class) val month: YearMonth,
    val barcode: String,
    val amount: Money,
    @Serializable(LocalDateSerializer::class) val due: LocalDate,
    /** Quando a linha foi copiada para pagar. Não confirma o pagamento. */
    @Serializable(LocalDateSerializer::class) val sentOn: LocalDate? = null,
    val cancelled: Boolean = false,
)

enum class SubscriptionStatus { ACTIVE, IGNORED, CANCELLED }

/** A resposta do usuário sobre uma cobrança que se repete. As cobranças saem dos lançamentos. */
@Serializable
data class Subscription(val key: String, val name: String, val status: SubscriptionStatus)

/**
 * Orçamento de um mês; `categoryId` nulo é o geral. Repetido, vale do mês em diante até outro; com
 * valor zero, encerra a repetição.
 */
@Serializable
data class Budget(
    val id: Long = 0,
    val categoryId: Long?,
    @Serializable(YearMonthSerializer::class) val month: YearMonth,
    val amount: Money,
    val recurring: Boolean = true,
)

@Serializable
data class Goal(
    val id: Long = 0,
    val name: String,
    val target: Money,
    @Serializable(LocalDateSerializer::class) val deadline: LocalDate? = null,
    val monthly: Money? = null,
    /** Onde o dinheiro fica; sem conta, conta como dentro do saldo livre. */
    val accountId: Long? = null,
)

/** Aporte numa meta; negativo é retirada. */
@Serializable
data class GoalEntry(
    val id: Long = 0,
    val goalId: Long,
    val amount: Money,
    @Serializable(LocalDateSerializer::class) val date: LocalDate,
)

enum class ReceivableKind(val label: String) {
    LOAN("Empréstimo"),
    REIMBURSEMENT("Reembolso"),
    SPLIT("Compra dividida"),
    EXPECTED("Pagamento esperado"),
    OTHER("Outro"),
}

/** Dinheiro que alguém deve. */
@Serializable
data class Receivable(
    val id: Long = 0,
    val kind: ReceivableKind,
    val person: String,
    val description: String = "",
    val amount: Money,
    @Serializable(LocalDateSerializer::class) val since: LocalDate,
    @Serializable(LocalDateSerializer::class) val due: LocalDate? = null,
    /** A compra que foi dividida. */
    val transactionId: Long? = null,
    val writtenOff: Boolean = false,
)

@Serializable
data class ReceivablePayment(
    val id: Long = 0,
    val receivableId: Long,
    val amount: Money,
    @Serializable(LocalDateSerializer::class) val date: LocalDate,
    val transactionId: Long? = null,
)

/** Um arquivo importado. */
@Serializable
data class ImportBatch(
    val id: Long = 0,
    val importedAt: Long,
    val fileName: String,
    val accountId: Long? = null,
    val cardId: Long? = null,
    /** Somado ao saldo inicial quando o usuário quis manter o saldo atual. */
    val openingAdjustment: Money = Money(0),
)

/** Uma linha do arquivo e o lançamento que ela virou, ou que já era. */
@Serializable
data class ImportItem(
    val batchId: Long,
    val transactionId: Long,
    val key: String,
    /** Criado pela importação: desfazer exclui. */
    val created: Boolean = false,
    /** Como o lançamento era antes de virar transferência: desfazer devolve. */
    val previous: Transaction? = null,
    /** Quanto este lançamento ajustou o saldo inicial para o saldo atual não mudar. */
    val adjustment: Money = Money(0),
)

/** Retrato dos dados do usuário; os cálculos são funções sobre ele. */
@Serializable
data class Ledger(
    val accounts: List<Account> = emptyList(),
    val cards: List<Card> = emptyList(),
    val categories: List<Category> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    val captures: List<CaptureRecord> = emptyList(),
    val commitments: List<Commitment> = emptyList(),
    val settlements: List<Settlement> = emptyList(),
    val imports: List<ImportBatch> = emptyList(),
    val importItems: List<ImportItem> = emptyList(),
    val slips: List<BillSlip> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val goalEntries: List<GoalEntry> = emptyList(),
    val receivables: List<Receivable> = emptyList(),
    val receivablePayments: List<ReceivablePayment> = emptyList(),
)
