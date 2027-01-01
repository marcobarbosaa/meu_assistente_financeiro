package br.com.assistentefinanceiro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

/** Tudo lido numa só transação, para a tela nunca ver metade de uma gravação. */
data class Snapshot(
    val accounts: List<AccountEntity>,
    val cards: List<CardEntity>,
    val categories: List<CategoryEntity>,
    val entries: List<EntryEntity>,
    val splits: List<SplitEntity>,
    val history: List<HistoryEntity>,
    val captures: List<CaptureEntity>,
    val commitments: List<CommitmentEntity>,
    val settlements: List<SettlementEntity>,
    val imports: List<ImportBatchEntity>,
    val importItems: List<ImportItemEntity>,
    val slips: List<SlipEntity>,
    val subscriptions: List<SubscriptionEntity>,
    val budgets: List<BudgetEntity>,
    val goals: List<GoalEntity>,
    val goalEntries: List<GoalEntryEntity>,
    val receivables: List<ReceivableEntity>,
    val receivablePayments: List<ReceivablePaymentEntity>,
)

/** Um lançamento gravado por uma importação; [previous] quando ele já existia. */
data class ImportedEntry(
    val key: String,
    val entry: EntryEntity,
    val splits: List<SplitEntity>,
    val changes: List<HistoryEntity>,
    val previous: String?,
    val adjustmentCents: Long = 0,
)

@Dao
abstract class FinanceDao {
    @Query("SELECT * FROM account ORDER BY id") abstract suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM card ORDER BY id") abstract suspend fun cards(): List<CardEntity>
    @Query("SELECT * FROM category ORDER BY id") abstract suspend fun categories(): List<CategoryEntity>
    @Query("SELECT * FROM entry ORDER BY id") abstract suspend fun entries(): List<EntryEntity>
    @Query("SELECT * FROM split ORDER BY id") abstract suspend fun splits(): List<SplitEntity>
    @Query("SELECT * FROM history ORDER BY id") abstract suspend fun history(): List<HistoryEntity>
    @Query("SELECT * FROM source_record ORDER BY id") abstract suspend fun captures(): List<CaptureEntity>

    @Query("SELECT * FROM commitment ORDER BY id") abstract suspend fun commitments(): List<CommitmentEntity>

    @Query("SELECT * FROM settlement ORDER BY commitmentId, month")
    abstract suspend fun settlements(): List<SettlementEntity>

    @Upsert abstract suspend fun upsert(commitment: CommitmentEntity): Long
    @Insert abstract suspend fun insertCommitments(items: List<CommitmentEntity>)
    @Insert abstract suspend fun insertSettlement(item: SettlementEntity)
    @Insert abstract suspend fun insertSettlements(items: List<SettlementEntity>)
    @Query("DELETE FROM commitment WHERE id = :id") abstract suspend fun deleteCommitment(id: Long)
    @Query("DELETE FROM commitment") abstract suspend fun clearCommitments()
    @Query("DELETE FROM settlement WHERE commitmentId = :commitmentId AND month = :month")
    abstract suspend fun deleteSettlement(commitmentId: Long, month: String)

    /** Cria o lançamento e resolve o mês, tudo ou nada. */
    @Transaction
    open suspend fun pay(
        commitmentId: Long,
        month: String,
        entry: EntryEntity,
        splits: List<SplitEntity>,
        changes: List<HistoryEntity>,
    ): Long {
        val id = saveEntry(entry, splits, changes)
        insertSettlement(SettlementEntity(commitmentId, month, id))
        return id
    }

    @Query("DELETE FROM settlement WHERE commitmentId = :commitmentId")
    abstract suspend fun clearSettlementsOf(commitmentId: Long)

    /** Um lançamento que deixou de ser pagamento (ou recebimento) não segura a conta resolvida. */
    @Query(
        "DELETE FROM settlement WHERE transactionId = :entryId AND commitmentId IN (SELECT id FROM commitment " +
            "WHERE (kind = 'PAYABLE' AND :type != 'EXPENSE') OR (kind = 'RECEIVABLE' AND :type != 'INCOME'))",
    )
    abstract suspend fun reopenMismatched(entryId: Long, type: String)

    @Query("SELECT * FROM import_batch ORDER BY id") abstract suspend fun imports(): List<ImportBatchEntity>

    @Query("SELECT * FROM import_item ORDER BY batchId, itemKey")
    abstract suspend fun importItems(): List<ImportItemEntity>

    @Insert abstract suspend fun insertImport(batch: ImportBatchEntity): Long
    @Insert abstract suspend fun insertImports(items: List<ImportBatchEntity>)
    @Insert abstract suspend fun insertImportItems(items: List<ImportItemEntity>)
    @Query("DELETE FROM import_batch WHERE id = :id") abstract suspend fun deleteImport(id: Long)
    @Query("DELETE FROM import_batch") abstract suspend fun clearImports()
    @Query("UPDATE account SET openingBalanceCents = openingBalanceCents + :cents WHERE id = :id")
    abstract suspend fun shiftOpeningBalance(id: Long, cents: Long)

    /** Grava o arquivo inteiro ou nada. */
    @Transaction
    open suspend fun writeImport(
        batch: ImportBatchEntity,
        entries: List<ImportedEntry>,
        links: List<ImportItemEntity>,
    ): Long {
        val id = insertImport(batch)
        val written = entries.map {
            val entryId = saveEntry(it.entry, it.splits, it.changes)
            ImportItemEntity(
                id, it.key, entryId, created = it.previous == null, previous = it.previous,
                adjustmentCents = it.adjustmentCents,
            )
        }
        insertImportItems(written + links.map { it.copy(batchId = id) })
        batch.accountId?.let { shiftOpeningBalance(it, batch.openingAdjustmentCents) }
        return id
    }

    @Transaction
    open suspend fun undoImport(batch: ImportBatchEntity, delete: List<Long>, restore: List<ImportedEntry>) {
        restore.forEach { saveEntry(it.entry, it.splits, it.changes) }
        delete.forEach { deleteEntry(it) }
        batch.accountId?.let { shiftOpeningBalance(it, -batch.openingAdjustmentCents) }
        deleteImport(batch.id)
    }

    @Query(
        "UPDATE account SET openingBalanceCents = openingBalanceCents - COALESCE((SELECT SUM(i.adjustmentCents) " +
            "FROM import_item i JOIN import_batch b ON b.id = i.batchId " +
            "WHERE i.transactionId = :entryId AND b.accountId = account.id), 0)",
    )
    abstract suspend fun releaseBalanceOf(entryId: Long)

    @Query(
        "UPDATE import_batch SET openingAdjustmentCents = openingAdjustmentCents - COALESCE((SELECT " +
            "SUM(adjustmentCents) FROM import_item WHERE batchId = import_batch.id AND transactionId = :entryId), 0)",
    )
    abstract suspend fun releaseAdjustmentOf(entryId: Long)

    /** Excluir um lançamento importado devolve a parte dele no ajuste do saldo inicial. */
    @Transaction
    open suspend fun removeEntry(id: Long) {
        releaseBalanceOf(id)
        releaseAdjustmentOf(id)
        deleteEntry(id)
    }

    @Query("SELECT * FROM bill_slip ORDER BY commitmentId, month") abstract suspend fun slips(): List<SlipEntity>
    @Query("SELECT * FROM subscription ORDER BY merchantKey")
    abstract suspend fun subscriptions(): List<SubscriptionEntity>

    @Insert abstract suspend fun insertSlips(items: List<SlipEntity>)
    @Upsert abstract suspend fun upsert(slip: SlipEntity)
    @Upsert abstract suspend fun upsert(subscription: SubscriptionEntity)
    @Insert abstract suspend fun insertSubscriptions(items: List<SubscriptionEntity>)
    @Query("DELETE FROM bill_slip WHERE commitmentId = :commitmentId AND month = :month")
    abstract suspend fun deleteSlip(commitmentId: Long, month: String)
    @Query("DELETE FROM bill_slip WHERE commitmentId = :commitmentId")
    abstract suspend fun deleteSlipsOf(commitmentId: Long)
    @Query("DELETE FROM subscription WHERE merchantKey = :key") abstract suspend fun deleteSubscription(key: String)
    @Query("DELETE FROM subscription") abstract suspend fun clearSubscriptions()

    @Query("SELECT * FROM budget ORDER BY month, id") abstract suspend fun budgets(): List<BudgetEntity>
    @Upsert abstract suspend fun upsert(item: BudgetEntity): Long
    @Insert abstract suspend fun insertBudgets(items: List<BudgetEntity>)
    @Query("DELETE FROM budget WHERE id = :id") abstract suspend fun deleteBudget(id: Long)
    @Query("DELETE FROM budget") abstract suspend fun clearBudgets()

    @Query("SELECT * FROM goal ORDER BY id") abstract suspend fun goals(): List<GoalEntity>
    @Upsert abstract suspend fun upsert(item: GoalEntity): Long
    @Insert abstract suspend fun insertGoals(items: List<GoalEntity>)
    @Query("DELETE FROM goal WHERE id = :id") abstract suspend fun deleteGoal(id: Long)
    @Query("DELETE FROM goal") abstract suspend fun clearGoals()

    @Query("SELECT * FROM goal_entry ORDER BY id") abstract suspend fun goalEntries(): List<GoalEntryEntity>
    @Upsert abstract suspend fun upsert(item: GoalEntryEntity): Long
    @Insert abstract suspend fun insertGoalEntries(items: List<GoalEntryEntity>)
    @Query("DELETE FROM goal_entry WHERE id = :id") abstract suspend fun deleteGoalEntry(id: Long)
    @Query("DELETE FROM goal_entry") abstract suspend fun clearGoalEntries()

    @Query("SELECT * FROM receivable ORDER BY id") abstract suspend fun receivables(): List<ReceivableEntity>
    @Upsert abstract suspend fun upsert(item: ReceivableEntity): Long
    @Insert abstract suspend fun insertReceivables(items: List<ReceivableEntity>)
    @Query("DELETE FROM receivable WHERE id = :id") abstract suspend fun deleteReceivable(id: Long)
    @Query("DELETE FROM receivable") abstract suspend fun clearReceivables()

    @Query("SELECT * FROM receivable_payment ORDER BY id") abstract suspend fun receivablePayments(): List<ReceivablePaymentEntity>
    @Upsert abstract suspend fun upsert(item: ReceivablePaymentEntity): Long
    @Insert abstract suspend fun insertReceivablePayments(items: List<ReceivablePaymentEntity>)
    @Query("DELETE FROM receivable_payment WHERE id = :id") abstract suspend fun deleteReceivablePayment(id: Long)
    @Query("DELETE FROM receivable_payment") abstract suspend fun clearReceivablePayments()

    /** Um lançamento que deixou de ser entrada não paga dívida. */
    @Query("DELETE FROM receivable_payment WHERE transactionId = :entryId AND :type NOT IN ('INCOME', 'REFUND')")
    abstract suspend fun releaseMismatchedPayment(entryId: Long, type: String)

    /** Cria o lançamento e registra o pagamento da dívida, tudo ou nada. */
    @Transaction
    open suspend fun receive(
        payment: ReceivablePaymentEntity,
        entry: EntryEntity,
        splits: List<SplitEntity>,
        changes: List<HistoryEntity>,
    ): Long {
        val id = saveEntry(entry, splits, changes)
        upsert(payment.copy(transactionId = id))
        return id
    }

    /** A conta nova e o boleto dela, tudo ou nada. */
    @Transaction
    open suspend fun writeBill(commitment: CommitmentEntity, slip: SlipEntity): Long {
        val id = upsert(commitment).takeIf { commitment.id == 0L } ?: commitment.id
        upsert(slip.copy(commitmentId = id))
        return id
    }

    /** Grava a conta e refaz o boleto dela, quando a edição muda o que ele diz. */
    @Transaction
    open suspend fun writeCommitment(commitment: CommitmentEntity, slips: List<SlipEntity>?): Long {
        val id = upsert(commitment).takeIf { commitment.id == 0L } ?: commitment.id
        if (slips != null) {
            deleteSlipsOf(id)
            insertSlips(slips)
        }
        return id
    }

    @Insert abstract suspend fun insertCapture(item: CaptureEntity): Long
    @Insert abstract suspend fun insertCaptures(items: List<CaptureEntity>)
    @Query("DELETE FROM source_record") abstract suspend fun clearCaptures()
    @Query("UPDATE source_record SET ignored = 1 WHERE id = :id AND transactionId IS NULL")
    abstract suspend fun ignoreCapture(id: Long)

    /** Só liga o que ainda está na fila; devolve quantas linhas mudaram. */
    @Query("UPDATE source_record SET transactionId = :entryId WHERE id = :id AND transactionId IS NULL AND ignored = 0")
    abstract suspend fun linkCapture(id: Long, entryId: Long): Int

    @Query("SELECT * FROM history WHERE entryId = :entryId ORDER BY id")
    abstract suspend fun historyOf(entryId: Long): List<HistoryEntity>

    @Upsert abstract suspend fun upsert(account: AccountEntity): Long
    @Upsert abstract suspend fun upsert(card: CardEntity): Long
    @Upsert abstract suspend fun upsert(category: CategoryEntity): Long
    @Upsert abstract suspend fun upsert(entry: EntryEntity): Long

    @Insert abstract suspend fun insertAccounts(items: List<AccountEntity>)
    @Insert abstract suspend fun insertCards(items: List<CardEntity>)
    @Insert abstract suspend fun insertCategories(items: List<CategoryEntity>)
    @Insert abstract suspend fun insertEntries(items: List<EntryEntity>)
    @Insert abstract suspend fun insertSplits(items: List<SplitEntity>)
    @Insert abstract suspend fun insertHistory(items: List<HistoryEntity>)

    @Query("SELECT COUNT(*) FROM entry WHERE accountId = :id OR toAccountId = :id")
    abstract suspend fun entriesOfAccount(id: Long): Int

    @Query("SELECT COUNT(*) FROM entry WHERE cardId = :id")
    abstract suspend fun entriesOfCard(id: Long): Int

    @Query("DELETE FROM account WHERE id = :id") abstract suspend fun deleteAccount(id: Long)
    @Query("DELETE FROM card WHERE id = :id") abstract suspend fun deleteCard(id: Long)
    @Query("DELETE FROM category WHERE id = :id") abstract suspend fun deleteCategory(id: Long)
    @Query("DELETE FROM entry WHERE id = :id") abstract suspend fun deleteEntry(id: Long)
    @Query("DELETE FROM split WHERE entryId = :entryId") abstract suspend fun deleteSplits(entryId: Long)

    @Query("DELETE FROM account") abstract suspend fun clearAccounts()
    @Query("DELETE FROM card") abstract suspend fun clearCards()
    @Query("DELETE FROM category") abstract suspend fun clearCategories()
    @Query("DELETE FROM entry") abstract suspend fun clearEntries()

    @Transaction
    open suspend fun snapshot() =
        Snapshot(
            accounts(), cards(), categories(), entries(), splits(), history(), captures(),
            commitments(), settlements(), imports(), importItems(), slips(), subscriptions(),
            budgets(), goals(), goalEntries(), receivables(), receivablePayments(),
        )

    /** Cria o lançamento e liga as capturas; se uma já foi tratada, nada é gravado. */
    @Transaction
    open suspend fun confirm(
        captureIds: List<Long>,
        entry: EntryEntity,
        splits: List<SplitEntity>,
        changes: List<HistoryEntity>,
    ): Long {
        val id = saveEntry(entry, splits, changes)
        captureIds.forEach { check(linkCapture(it, id) == 1) { "Esta captura já foi tratada." } }
        return id
    }

    /** Grava o lançamento, troca as divisões e anota o histórico, tudo ou nada. */
    @Transaction
    open suspend fun saveEntry(entry: EntryEntity, splits: List<SplitEntity>, changes: List<HistoryEntity>): Long {
        val id = if (entry.id == 0L) upsert(entry) else entry.id.also { upsert(entry) }
        deleteSplits(id)
        insertSplits(splits.map { it.copy(entryId = id) })
        insertHistory(changes)
        reopenMismatched(id, entry.type)
        releaseMismatchedPayment(id, entry.type)
        return id
    }

    @Transaction
    open suspend fun deleteAccountIfUnused(id: Long): Boolean =
        (entriesOfAccount(id) == 0).also { unused -> if (unused) deleteAccount(id) }

    @Transaction
    open suspend fun deleteCardIfUnused(id: Long): Boolean =
        (entriesOfCard(id) == 0).also { unused -> if (unused) deleteCard(id) }

    @Transaction
    open suspend fun replaceAll(data: Snapshot) {
        // A ordem respeita as chaves estrangeiras; divisões e histórico saem junto com o lançamento.
        clearCaptures()
        clearImports()
        clearSubscriptions()
        clearCommitments()
        clearBudgets()
        clearGoals()
        clearReceivables()
        clearEntries()
        clearAccounts()
        clearCards()
        clearCategories()
        insertAccounts(data.accounts)
        insertCards(data.cards)
        insertCategories(data.categories)
        insertEntries(data.entries)
        insertSplits(data.splits)
        insertHistory(data.history)
        insertCaptures(data.captures)
        insertCommitments(data.commitments)
        insertSettlements(data.settlements)
        insertImports(data.imports)
        insertImportItems(data.importItems)
        insertSlips(data.slips)
        insertSubscriptions(data.subscriptions)
        insertBudgets(data.budgets)
        insertGoals(data.goals)
        insertGoalEntries(data.goalEntries)
        insertReceivables(data.receivables)
        insertReceivablePayments(data.receivablePayments)
    }
}
