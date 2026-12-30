package br.com.assistentefinanceiro.data

import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.backup.BackupData
import br.com.assistentefinanceiro.domain.ledger.TransactionError
import br.com.assistentefinanceiro.domain.ledger.changesBetween
import br.com.assistentefinanceiro.domain.ledger.isRepeat
import br.com.assistentefinanceiro.domain.ledger.validate
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Category
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.HistoryEntry
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.validate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

class InvalidTransactionException(val errors: List<TransactionError>) :
    RuntimeException(errors.joinToString(" ") { it.message })

class FinanceRepository(
    private val db: AppDatabase,
    private val codec: BackupCodec = BackupCodec(),
) {
    private val dao = db.finance()

    // Ler o estado anterior e gravar o novo não pode ser intercalado com outra gravação.
    private val writes = Mutex()

    val ledger: Flow<Ledger> = db.invalidationTracker
        .createFlow("account", "card", "category", "entry", "split", "source_record", "commitment", "settlement")
        .map { dao.snapshot().toLedger() }

    suspend fun save(account: Account): Long = writes.withLock {
        val entity = account.toEntity()
        dao.upsert(entity).takeIf { account.id == 0L } ?: account.id
    }

    suspend fun save(card: Card): Long = writes.withLock {
        dao.upsert(card.toEntity()).takeIf { card.id == 0L } ?: card.id
    }

    suspend fun save(category: Category): Long = writes.withLock {
        dao.upsert(CategoryEntity(category.id, category.name)).takeIf { category.id == 0L } ?: category.id
    }

    suspend fun save(transaction: Transaction): Long = writes.withLock {
        val book = dao.snapshot().toLedger()
        dao.saveEntry(transaction.toEntity(), splitsOf(transaction), changes(book, transaction))
    }

    private fun splitsOf(transaction: Transaction) =
        transaction.splits.map { SplitEntity(0, transaction.id, it.categoryId, it.amount.cents) }

    /** Recusa o que é inválido e devolve o que mudou em relação ao lançamento já gravado. */
    private fun changes(book: Ledger, transaction: Transaction): List<HistoryEntity> {
        val errors = book.validate(transaction)
        if (errors.isNotEmpty()) throw InvalidTransactionException(errors)
        val previous = book.transactions.firstOrNull { it.id == transaction.id }
        val now = System.currentTimeMillis()
        return previous?.let { book.changesBetween(it, transaction) }.orEmpty()
            .map { HistoryEntity(0, transaction.id, now, it.field, it.before, it.after) }
    }

    /** `false` quando é repetição de uma notificação já guardada. */
    suspend fun addCapture(record: CaptureRecord): Boolean = writes.withLock {
        val saved = dao.captures().map { it.toModel() }
        !isRepeat(record, saved) && dao.insertCapture(record.copy(id = 0).toEntity()) > 0
    }

    /**
     * Grava o lançamento das capturas e as tira da fila, tudo ou nada. Com `id` 0 cria; com o de
     * um lançamento existente, altera (por exemplo, para juntar as pontas de uma transferência).
     */
    suspend fun confirmCapture(captureIds: List<Long>, transaction: Transaction): Long = writes.withLock {
        require(captureIds.isNotEmpty())
        val book = dao.snapshot().toLedger()
        dao.confirm(
            captureIds,
            transaction.toEntity(),
            splitsOf(transaction),
            changes(book, transaction),
        )
    }

    /** A captura é de um lançamento que já existe: nada novo é criado. */
    suspend fun linkCapture(captureId: Long, transactionId: Long) = writes.withLock {
        check(dao.linkCapture(captureId, transactionId) == 1) { "Esta captura já foi tratada." }
    }

    suspend fun ignoreCapture(captureId: Long) = writes.withLock { dao.ignoreCapture(captureId) }

    suspend fun save(commitment: Commitment): Long = writes.withLock {
        val errors = commitment.validate()
        require(errors.isEmpty()) { errors.joinToString(" ") { it.message } }
        val previous = dao.commitments().firstOrNull { it.id == commitment.id }
        if (previous != null && previous.kind != commitment.kind.name) dao.clearSettlementsOf(commitment.id)
        dao.upsert(commitment.toEntity()).takeIf { commitment.id == 0L } ?: commitment.id
    }

    suspend fun deleteCommitment(id: Long) = writes.withLock { dao.deleteCommitment(id) }

    /** Registra o pagamento (ou recebimento) de um mês que ainda está em aberto. */
    suspend fun pay(commitmentId: Long, month: YearMonth, transaction: Transaction): Long = writes.withLock {
        require(transaction.id == 0L)
        val book = dao.snapshot().toLedger()
        book.checkOpen(commitmentId, month)
        book.checkKind(commitmentId, transaction.type)
        dao.pay(commitmentId, month.toString(), transaction.toEntity(), splitsOf(transaction), changes(book, transaction))
    }

    /** Resolve o mês com um lançamento que já existe, ou sem lançamento nenhum. */
    suspend fun settle(commitmentId: Long, month: YearMonth, transactionId: Long?) = writes.withLock {
        val book = dao.snapshot().toLedger()
        book.checkOpen(commitmentId, month)
        check(transactionId == null || book.settlements.none { it.transactionId == transactionId }) {
            "Este lançamento já paga outra conta."
        }
        book.transactions.firstOrNull { it.id == transactionId }?.let { book.checkKind(commitmentId, it.type) }
        dao.insertSettlement(SettlementEntity(commitmentId, month.toString(), transactionId))
    }

    suspend fun unsettle(commitmentId: Long, month: YearMonth) = writes.withLock {
        dao.deleteSettlement(commitmentId, month.toString())
    }

    private fun Ledger.checkOpen(commitmentId: Long, month: YearMonth) {
        check(commitments.any { it.id == commitmentId }) { "Conta não encontrada." }
        val done = settlements.any { it.commitmentId == commitmentId && it.month == month }
        check(!done) { "Este vencimento já foi resolvido." }
    }

    private fun Ledger.checkKind(commitmentId: Long, type: TransactionType) {
        val expected = when (commitments.first { it.id == commitmentId }.kind) {
            CommitmentKind.PAYABLE -> TransactionType.EXPENSE
            CommitmentKind.RECEIVABLE -> TransactionType.INCOME
        }
        check(type == expected) { "Esta conta só é resolvida por um lançamento de ${expected.label.lowercase()}." }
    }

    suspend fun history(transactionId: Long): List<HistoryEntry> =
        dao.historyOf(transactionId).map { it.toModel() }

    suspend fun deleteTransaction(id: Long) = writes.withLock { dao.deleteEntry(id) }

    /** `false` quando há lançamentos usando a conta; nesse caso nada muda. */
    suspend fun deleteAccount(id: Long): Boolean = writes.withLock { dao.deleteAccountIfUnused(id) }

    suspend fun deleteCard(id: Long): Boolean = writes.withLock { dao.deleteCardIfUnused(id) }

    suspend fun deleteCategory(id: Long) = writes.withLock { dao.deleteCategory(id) }

    suspend fun export(password: CharArray): ByteArray = withContext(Dispatchers.Default) {
        val snapshot = dao.snapshot()
        codec.encrypt(BackupData(snapshot.toLedger(), snapshot.history.map { it.toModel() }), password)
    }

    /** Substitui todos os dados. O arquivo é validado por inteiro antes de qualquer exclusão. */
    suspend fun restore(file: ByteArray, password: CharArray) {
        val data = withContext(Dispatchers.Default) { codec.decrypt(file, password) }
        writes.withLock { dao.replaceAll(data.toSnapshot()) }
    }
}

private fun Account.toEntity() =
    AccountEntity(id, institutionId, name, openingBalance.cents, inFreeBalance)

private fun Commitment.toEntity() = CommitmentEntity(
    id, kind.name, description, amount.cents, firstDue.toString(), monthly, lastDue?.toString(), estimated,
)

private fun Card.toEntity() = CardEntity(id, institutionId, name, limit?.cents, closingDay, dueDay)

private fun Transaction.toEntity() = EntryEntity(
    id, type.name, amount.cents, date.toString(), description,
    accountId, cardId, toAccountId, categoryId, notes, origin.name, installments, paidInstallments,
    invoice?.toString(),
)

private fun CaptureRecord.toEntity() = CaptureEntity(
    id, institutionId, receivedAt, postedWhen, date.toString(), text, amount.cents,
    suggestedType?.name, onCard, ignored, transactionId, key,
)

private fun CaptureEntity.toModel() = CaptureRecord(
    id, institution, receivedAt, postedWhen, LocalDate.parse(date), text, Money(amountCents),
    suggestedType?.let(TransactionType::valueOf), onCard, ignored, transactionId, notificationKey,
)

private fun HistoryEntity.toModel() = HistoryEntry(entryId, changedAt, field, oldValue, newValue)

private fun Snapshot.toLedger(): Ledger {
    val splitsByEntry = splits.groupBy { it.entryId }
    return Ledger(
        accounts = accounts.map {
            Account(it.id, it.institution, it.name, Money(it.openingBalanceCents), it.inFreeBalance)
        },
        cards = cards.map {
            Card(it.id, it.institution, it.name, it.limitCents?.let(::Money), it.closingDay, it.dueDay)
        },
        categories = categories.map { Category(it.id, it.name) },
        transactions = entries.map { entry ->
            Transaction(
                id = entry.id,
                type = TransactionType.valueOf(entry.type),
                amount = Money(entry.amountCents),
                date = LocalDate.parse(entry.date),
                description = entry.description,
                accountId = entry.accountId,
                cardId = entry.cardId,
                toAccountId = entry.toAccountId,
                categoryId = entry.categoryId,
                splits = splitsByEntry[entry.id].orEmpty().map { Split(it.categoryId, Money(it.amountCents)) },
                notes = entry.notes,
                origin = Origin.valueOf(entry.origin),
                installments = entry.installments,
                paidInstallments = entry.paidInstallments,
                invoice = entry.invoice?.let(YearMonth::parse),
            )
        },
        captures = captures.map { it.toModel() },
        commitments = commitments.map {
            Commitment(
                it.id, CommitmentKind.valueOf(it.kind), it.description, Money(it.amountCents),
                LocalDate.parse(it.firstDue), it.monthly, it.lastDue?.let(LocalDate::parse), it.estimated,
            )
        },
        settlements = settlements.map {
            Settlement(it.commitmentId, YearMonth.parse(it.month), it.transactionId)
        },
    )
}

private fun BackupData.toSnapshot() = Snapshot(
    accounts = ledger.accounts.map { it.toEntity() },
    cards = ledger.cards.map { it.toEntity() },
    categories = ledger.categories.map { CategoryEntity(it.id, it.name) },
    entries = ledger.transactions.map { it.toEntity() },
    splits = ledger.transactions.flatMap { item ->
        item.splits.map { SplitEntity(0, item.id, it.categoryId, it.amount.cents) }
    },
    history = history.map { HistoryEntity(0, it.transactionId, it.changedAt, it.field, it.before, it.after) },
    captures = ledger.captures.map { it.toEntity() },
    commitments = ledger.commitments.map { it.toEntity() },
    settlements = ledger.settlements.map { SettlementEntity(it.commitmentId, it.month.toString(), it.transactionId) },
)
