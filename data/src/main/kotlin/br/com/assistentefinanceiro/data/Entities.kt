package br.com.assistentefinanceiro.data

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
