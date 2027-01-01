package br.com.assistentefinanceiro.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val institution: String,
    val name: String,
    val openingBalanceCents: Long,
    @ColumnInfo(defaultValue = "1") val inFreeBalance: Boolean = true,
)

@Entity(tableName = "card")
data class CardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val institution: String,
    val name: String,
    val limitCents: Long?,
    val closingDay: Int,
    val dueDay: Int,
)

@Entity(tableName = "category")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

// "transaction" é palavra reservada do SQL.
@Entity(
    tableName = "entry",
    foreignKeys = [
        ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(AccountEntity::class, ["id"], ["toAccountId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(CardEntity::class, ["id"], ["cardId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(CategoryEntity::class, ["id"], ["categoryId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("accountId"), Index("toAccountId"), Index("cardId"), Index("categoryId")],
)
data class EntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val amountCents: Long,
    val date: String,
    val description: String,
    val accountId: Long?,
    val cardId: Long?,
    val toAccountId: Long?,
    val categoryId: Long?,
    val notes: String,
    val origin: String,
    @ColumnInfo(defaultValue = "1") val installments: Int = 1,
    @ColumnInfo(defaultValue = "0") val paidInstallments: Int = 0,
    val invoice: String? = null,
)

@Entity(
    tableName = "split",
    foreignKeys = [
        ForeignKey(EntryEntity::class, ["id"], ["entryId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(CategoryEntity::class, ["id"], ["categoryId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("entryId"), Index("categoryId")],
)
data class SplitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryId: Long,
    val categoryId: Long?,
    val amountCents: Long,
)

@Entity(
    tableName = "history",
    foreignKeys = [ForeignKey(EntryEntity::class, ["id"], ["entryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("entryId")],
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryId: Long,
    val changedAt: Long,
    val field: String,
    val oldValue: String,
    val newValue: String,
)

/** Evidência do que chegou. Excluir o lançamento solta a ligação e ela volta para a fila. */
@Entity(
    tableName = "source_record",
    foreignKeys = [
        ForeignKey(EntryEntity::class, ["id"], ["transactionId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("transactionId")],
)
data class CaptureEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val institution: String,
    val receivedAt: Long,
    val postedWhen: Long,
    val date: String,
    val text: String,
    val amountCents: Long,
    val suggestedType: String?,
    val onCard: Boolean,
    val ignored: Boolean,
    val transactionId: Long?,
    val notificationKey: String,
)

@Entity(tableName = "commitment")
data class CommitmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val description: String,
    val amountCents: Long,
    val firstDue: String,
    val monthly: Boolean,
    val lastDue: String?,
    val estimated: Boolean,
)

/** Excluir o lançamento reabre o mês; excluir o compromisso leva junto o que foi resolvido. */
@Entity(
    tableName = "settlement",
    primaryKeys = ["commitmentId", "month"],
    foreignKeys = [
        ForeignKey(CommitmentEntity::class, ["id"], ["commitmentId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(EntryEntity::class, ["id"], ["transactionId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["transactionId"], unique = true)],
)
data class SettlementEntity(
    val commitmentId: Long,
    val month: String,
    val transactionId: Long?,
)

/** O boleto de um mês de uma conta. Excluir a conta leva o boleto junto. */
@Entity(
    tableName = "bill_slip",
    primaryKeys = ["commitmentId", "month"],
    foreignKeys = [ForeignKey(CommitmentEntity::class, ["id"], ["commitmentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["barcode"], unique = true)],
)
data class SlipEntity(
    val commitmentId: Long,
    val month: String,
    val barcode: String,
    val amountCents: Long,
    val due: String,
    val sentOn: String?,
    val cancelled: Boolean,
)

@Entity(tableName = "subscription")
data class SubscriptionEntity(
    @PrimaryKey val merchantKey: String,
    val name: String,
    val status: String,
)

@Entity(
    tableName = "import_batch",
    foreignKeys = [
        ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(CardEntity::class, ["id"], ["cardId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("accountId"), Index("cardId")],
)
data class ImportBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val importedAt: Long,
    val fileName: String,
    val accountId: Long?,
    val cardId: Long?,
    val openingAdjustmentCents: Long,
)

/** Excluir o lançamento libera a linha para ser importada de novo. */
@Entity(
    tableName = "import_item",
    primaryKeys = ["batchId", "itemKey"],
    foreignKeys = [
        ForeignKey(ImportBatchEntity::class, ["id"], ["batchId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(EntryEntity::class, ["id"], ["transactionId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("transactionId")],
)
data class ImportItemEntity(
    val batchId: Long,
    val itemKey: String,
    val transactionId: Long,
    val created: Boolean,
    val previous: String?,
    val adjustmentCents: Long = 0,
)

/** `categoryId` nulo é o orçamento geral; a unicidade por categoria e mês é garantida no repositório. */
@Entity(
    tableName = "budget",
    foreignKeys = [ForeignKey(CategoryEntity::class, ["id"], ["categoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("categoryId")],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long?,
    val month: String,
    val amountCents: Long,
    val recurring: Boolean,
)

@Entity(
    tableName = "goal",
    foreignKeys = [ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("accountId")],
)
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetCents: Long,
    val deadline: String?,
    val monthlyCents: Long?,
    val accountId: Long?,
)

@Entity(
    tableName = "goal_entry",
    foreignKeys = [ForeignKey(GoalEntity::class, ["id"], ["goalId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("goalId")],
)
data class GoalEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goalId: Long,
    val amountCents: Long,
    val date: String,
)

@Entity(
    tableName = "receivable",
    foreignKeys = [ForeignKey(EntryEntity::class, ["id"], ["transactionId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("transactionId")],
)
data class ReceivableEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val person: String,
    val description: String,
    val amountCents: Long,
    val since: String,
    val due: String?,
    val transactionId: Long?,
    val writtenOff: Boolean,
)

/** Excluir o lançamento leva o pagamento junto e a dívida volta a ficar em aberto. */
@Entity(
    tableName = "receivable_payment",
    foreignKeys = [
        ForeignKey(ReceivableEntity::class, ["id"], ["receivableId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(EntryEntity::class, ["id"], ["transactionId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("receivableId"), Index("transactionId", unique = true)],
)
data class ReceivablePaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val receivableId: Long,
    val amountCents: Long,
    val date: String,
    val transactionId: Long?,
)
