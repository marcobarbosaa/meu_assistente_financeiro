package br.com.assistentefinanceiro.data

import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.backup.BackupData
import br.com.assistentefinanceiro.domain.billing.monthOfDue
import br.com.assistentefinanceiro.domain.billing.validateSlip
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.Subscription
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
import br.com.assistentefinanceiro.domain.importing.ImportPlan
import br.com.assistentefinanceiro.domain.importing.ImportTarget
import br.com.assistentefinanceiro.domain.importing.balanceChange
import br.com.assistentefinanceiro.domain.importing.decodeTransaction
import br.com.assistentefinanceiro.domain.importing.encodeTransaction
import br.com.assistentefinanceiro.domain.model.ImportBatch
import br.com.assistentefinanceiro.domain.model.ImportItem
import br.com.assistentefinanceiro.domain.ledger.TransactionError
import br.com.assistentefinanceiro.domain.ledger.changesBetween
import br.com.assistentefinanceiro.domain.ledger.isRepeat
import br.com.assistentefinanceiro.domain.ledger.validate
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Budget
import br.com.assistentefinanceiro.domain.model.Goal
import br.com.assistentefinanceiro.domain.model.GoalEntry
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.ReceivableKind
import br.com.assistentefinanceiro.domain.model.ReceivablePayment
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
import br.com.assistentefinanceiro.domain.planning.outstanding
import br.com.assistentefinanceiro.domain.planning.paidOf
import br.com.assistentefinanceiro.domain.planning.receivedAs
import br.com.assistentefinanceiro.domain.planning.usedTransactions
import br.com.assistentefinanceiro.domain.planning.validateEntry
import br.com.assistentefinanceiro.domain.planning.validatePayment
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
        .createFlow(
            "account", "card", "category", "entry", "split", "source_record", "commitment", "settlement", "import_batch", "import_item", "bill_slip", "subscription",
            "budget", "goal", "goal_entry", "receivable", "receivable_payment",
        )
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
        if (previous != null && previous.kind != commitment.kind.name) {
            check(dao.slips().none { it.commitmentId == commitment.id }) {
                "Exclua os boletos desta conta antes de mudar o tipo."
            }
        }
        dao.writeCommitment(commitment.toEntity(), slipsAfter(commitment, previous))
    }

    /**
     * A conta única é o próprio boleto: mudar data ou valor muda os dois. `null` quando os boletos
     * ficam como estão, inclusive os de uma conta que era mensal.
     */
    private suspend fun slipsAfter(commitment: Commitment, previous: CommitmentEntity?): List<SlipEntity>? {
        if (previous == null || previous.monthly || commitment.monthly) return null
        val own = dao.slips().filter { it.commitmentId == commitment.id }
        val before = YearMonth.from(LocalDate.parse(previous.firstDue)).toString()
        val moved = own.firstOrNull { it.month == before } ?: return null
        val month = YearMonth.from(commitment.firstDue).toString()
        return own.filter { it.month != before && it.month != month } +
            moved.copy(month = month, amountCents = commitment.amount.cents, due = commitment.firstDue.toString())
    }

    /**
     * Cadastra um boleto. Com [commitment] sem id, cria a conta única que ele paga; senão, ele passa a
     * valer para o mês dele na conta prevista.
     */
    suspend fun addBill(commitment: Commitment, slip: BillSlip): Long = writes.withLock {
        val errors = dao.snapshot().toLedger().validateSlip(slip, commitment)
        check(errors.isEmpty()) { errors.joinToString(" ") { it.message } }
        // A conta nova, ou a única já prevista, passa a ser o boleto; a mensal só muda naquele mês.
        val once = commitment.id == 0L || !commitment.monthly
        val account = if (once) {
            commitment.copy(amount = slip.amount, firstDue = slip.due, monthly = false, lastDue = null, estimated = false)
        } else {
            commitment
        }
        val month = if (once) slip.monthOfDue() else slip.month
        dao.writeBill(account.toEntity(), slip.copy(month = month).toEntity())
    }

    /** A linha foi levada ao banco: fica em verificação até haver evidência. */
    suspend fun markSent(commitmentId: Long, month: YearMonth, date: LocalDate) =
        // Vale a primeira cópia: copiar de novo não esconde um pagamento feito entre as duas.
        changeSlip(commitmentId, month) { it.copy(sentOn = it.sentOn ?: date.toString()) }

    suspend fun setCancelled(commitmentId: Long, month: YearMonth, cancelled: Boolean) =
        changeSlip(commitmentId, month) { it.copy(cancelled = cancelled, sentOn = null) }

    private suspend fun changeSlip(commitmentId: Long, month: YearMonth, change: (SlipEntity) -> SlipEntity) =
        writes.withLock {
            val slip = dao.slips().firstOrNull { it.commitmentId == commitmentId && it.month == month.toString() }
            dao.upsert(change(checkNotNull(slip) { "Boleto não encontrado." }))
        }

    suspend fun removeSlip(commitmentId: Long, month: YearMonth) = writes.withLock {
        dao.deleteSlip(commitmentId, month.toString())
    }

    suspend fun save(subscription: Subscription) = writes.withLock {
        dao.upsert(subscription.toEntity())
    }

    suspend fun forgetSubscription(key: String) = writes.withLock { dao.deleteSubscription(key) }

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
        check(transactionId == null || transactionId !in book.usedTransactions()) {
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

    /** Grava o que foi escolhido na prévia. [keepBalance] ajusta o saldo inicial para o atual não mudar. */
    suspend fun import(batch: ImportBatch, plan: ImportPlan, keepBalance: Boolean, today: LocalDate): Long =
        writes.withLock {
            val book = dao.snapshot().toLedger()
            require(plan.create.isNotEmpty() || plan.convert.isNotEmpty() || plan.link.isNotEmpty())
            val target = ImportTarget(batch.accountId, batch.cardId)
            val batches = book.imports.filter { it.accountId == batch.accountId && it.cardId == batch.cardId }
                .map { it.id }.toSet()
            val known = book.importItems.filter { it.batchId in batches }.map { it.key }.toSet()
            val keys = plan.create.map { it.first } + plan.convert.map { it.first } + plan.link.map { it.first }
            check(keys.none { it in known }) { "Estas linhas já foram importadas." }

            // Quanto cada lançamento mexeria no saldo, para devolver se ele for excluído depois.
            fun adjustment(item: Transaction, converted: Boolean): Long {
                if (!keepBalance) return 0
                val one = listOf("" to item)
                val alone = if (converted) ImportPlan(emptyList(), emptyList(), one) else ImportPlan(one, emptyList(), emptyList())
                return -book.balanceChange(alone, target, today).cents
            }
            val created = plan.create.map { (key, item) ->
                ImportedEntry(
                    key, item.toEntity(), splitsOf(item), changes(book, item), previous = null,
                    adjustmentCents = adjustment(item, converted = false),
                )
            }
            val converted = plan.convert.map { (key, item) ->
                val before = checkNotNull(book.transactions.firstOrNull { it.id == item.id }) {
                    "Um lançamento mudou. Abra o arquivo de novo."
                }
                ImportedEntry(
                    key, item.toEntity(), splitsOf(item), changes(book, item), encodeTransaction(before),
                    adjustment(item, converted = true),
                )
            }
            val links = plan.link.map { (key, id) -> ImportItemEntity(0, key, id, created = false, previous = null) }
            val entries = created + converted
            val total = Money(entries.sumOf { it.adjustmentCents })
            dao.writeImport(batch.copy(id = 0, openingAdjustment = total).toEntity(), entries, links)
        }

    /** Exclui o que a importação criou e devolve como era o que ela mudou. */
    suspend fun undoImport(batchId: Long) = writes.withLock {
        val book = dao.snapshot().toLedger()
        val batch = checkNotNull(book.imports.firstOrNull { it.id == batchId }) { "Importação não encontrada." }
        val items = book.importItems.filter { it.batchId == batchId }
        val changed = items.filter { it.created || it.previous != null }.map { it.transactionId }.toSet()
        val later = book.importItems.firstOrNull { it.batchId > batchId && it.transactionId in changed }
        check(later == null) {
            val name = book.imports.first { it.id == later?.batchId }.fileName
            "Desfaça antes a importação de $name, que usa os mesmos lançamentos."
        }
        val categories = book.categories.map { it.id }.toSet()
        val restore = items.mapNotNull { item ->
            val previous = item.previous ?: return@mapNotNull null
            // A categoria pode ter sido excluída depois da importação.
            val before = previous.copy(
                categoryId = previous.categoryId?.takeIf { it in categories },
                splits = previous.splits.map { part -> part.copy(categoryId = part.categoryId?.takeIf { it in categories }) },
            )
            ImportedEntry(item.key, before.toEntity(), splitsOf(before), changes(book, before), previous = null)
        }
        dao.undoImport(batch.toEntity(), items.filter { it.created }.map { it.transactionId }, restore)
    }

    /** Um por categoria e mês: gravar de novo substitui. */
    suspend fun save(budget: Budget): Long = writes.withLock {
        val errors = budget.validate()
        require(errors.isEmpty()) { errors.joinToString(" ") { it.message } }
        val same = dao.budgets().firstOrNull {
            it.categoryId == budget.categoryId && it.month == budget.month.toString()
        }
        val id = same?.id ?: 0
        dao.upsert(budget.copy(id = id).toEntity()).takeIf { id == 0L } ?: id
    }

    suspend fun save(goal: Goal): Long = writes.withLock {
        val errors = goal.validate()
        require(errors.isEmpty()) { errors.joinToString(" ") { it.message } }
        dao.upsert(goal.toEntity()).takeIf { goal.id == 0L } ?: goal.id
    }

    suspend fun deleteGoal(id: Long) = writes.withLock { dao.deleteGoal(id) }

    suspend fun add(entry: GoalEntry): Long = writes.withLock {
        val errors = dao.snapshot().toLedger().validateEntry(entry)
        check(errors.isEmpty()) { errors.joinToString(" ") { it.message } }
        dao.upsert(entry.copy(id = 0).toEntity())
    }

    suspend fun deleteGoalEntry(id: Long) = writes.withLock {
        val entries = dao.goalEntries()
        val entry = entries.firstOrNull { it.id == id } ?: return@withLock
        val left = entries.filter { it.goalId == entry.goalId && it.id != id }.sumOf { it.amountCents }
        check(left >= 0) { "Sem este aporte, as retiradas passariam do guardado. Exclua a retirada antes." }
        dao.deleteGoalEntry(id)
    }

    suspend fun save(receivable: Receivable): Long = writes.withLock {
        val errors = receivable.validate()
        require(errors.isEmpty()) { errors.joinToString(" ") { it.message } }
        val book = dao.snapshot().toLedger()
        val previous = book.receivables.firstOrNull { it.id == receivable.id }
        // Só a redução é barrada: um lançamento ligado pode ter sido aumentado depois.
        val lowered = previous != null && receivable.amount < previous.amount
        check(!lowered || book.paidOf(receivable) <= receivable.amount) {
            "O valor não pode ser menor do que o já recebido."
        }
        dao.upsert(receivable.toEntity()).takeIf { receivable.id == 0L } ?: receivable.id
    }

    suspend fun deleteReceivable(id: Long) = writes.withLock { dao.deleteReceivable(id) }

    /** Cria o lançamento do que entrou e abate da dívida. */
    suspend fun receive(receivableId: Long, transaction: Transaction): Long = writes.withLock {
        require(transaction.id == 0L)
        val book = dao.snapshot().toLedger()
        val payment = book.checkedPayment(receivableId, transaction.amount, transaction.date, transaction.type)
        dao.receive(payment, transaction.toEntity(), splitsOf(transaction), changes(book, transaction))
    }

    /** Abate com um lançamento que já existe, ou sem lançamento o que ainda falta. */
    suspend fun markReceived(receivableId: Long, transactionId: Long?, date: LocalDate) = writes.withLock {
        val book = dao.snapshot().toLedger()
        val existing = transactionId?.let { id ->
            check(id !in book.usedTransactions()) { "Este lançamento já paga outra conta." }
            checkNotNull(book.transactions.firstOrNull { it.id == id }) { "Lançamento não encontrado." }
        }
        val receivable = checkNotNull(book.receivables.firstOrNull { it.id == receivableId }) { "Registro não encontrado." }
        // Entrou como receita, mas devolve o que saiu: ao ligar, vira estorno.
        val refunds = receivable.kind.receivedAs == TransactionType.REFUND
        val fixed = existing?.takeIf { refunds && it.type == TransactionType.INCOME }
            ?.copy(type = TransactionType.REFUND)
        val payment = book.checkedPayment(
            receivableId, existing?.amount ?: book.outstanding(receivable), existing?.date ?: date,
            (fixed ?: existing)?.type ?: receivable.kind.receivedAs,
        )
        if (fixed == null) {
            dao.upsert(payment.copy(transactionId = transactionId))
        } else {
            dao.receive(payment, fixed.toEntity(), splitsOf(fixed), changes(book, fixed))
        }
        Unit
    }

    suspend fun removePayment(id: Long) = writes.withLock { dao.deleteReceivablePayment(id) }

    private fun Ledger.checkedPayment(
        receivableId: Long,
        amount: Money,
        date: LocalDate,
        type: TransactionType,
    ): ReceivablePaymentEntity {
        val receivable = checkNotNull(receivables.firstOrNull { it.id == receivableId }) { "Registro não encontrado." }
        val expected = receivable.kind.receivedAs
        check(type == expected) { "Este valor só é recebido por um lançamento de ${expected.label.lowercase()}." }
        val payment = ReceivablePayment(0, receivableId, amount, date)
        val errors = validatePayment(payment)
        check(errors.isEmpty()) { errors.joinToString(" ") { it.message } }
        return payment.toEntity()
    }

    suspend fun history(transactionId: Long): List<HistoryEntry> =
        dao.historyOf(transactionId).map { it.toModel() }

    suspend fun deleteTransaction(id: Long) = writes.withLock { dao.removeEntry(id) }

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

private fun BillSlip.toEntity() = SlipEntity(
    commitmentId, month.toString(), barcode, amount.cents, due.toString(), sentOn?.toString(), cancelled,
)

private fun Subscription.toEntity() = SubscriptionEntity(key, name, status.name)

private fun Budget.toEntity() = BudgetEntity(id, categoryId, month.toString(), amount.cents, recurring)

private fun Goal.toEntity() =
    GoalEntity(id, name, target.cents, deadline?.toString(), monthly?.cents, accountId)

private fun GoalEntry.toEntity() = GoalEntryEntity(id, goalId, amount.cents, date.toString())

private fun Receivable.toEntity() = ReceivableEntity(
    id, kind.name, person, description, amount.cents, since.toString(), due?.toString(), transactionId, writtenOff,
)

private fun ReceivablePayment.toEntity() =
    ReceivablePaymentEntity(id, receivableId, amount.cents, date.toString(), transactionId)

private fun Card.toEntity() = CardEntity(id, institutionId, name, limit?.cents, closingDay, dueDay)

private fun ImportBatch.toEntity() =
    ImportBatchEntity(id, importedAt, fileName, accountId, cardId, openingAdjustment.cents)

private fun ImportItem.toEntity() =
    ImportItemEntity(batchId, key, transactionId, created, previous?.let(::encodeTransaction), adjustment.cents)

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
        imports = imports.map {
            ImportBatch(it.id, it.importedAt, it.fileName, it.accountId, it.cardId, Money(it.openingAdjustmentCents))
        },
        importItems = importItems.map {
            ImportItem(
                it.batchId, it.transactionId, it.itemKey, it.created, it.previous?.let(::decodeTransaction),
                Money(it.adjustmentCents),
            )
        },
        slips = slips.map {
            BillSlip(
                it.commitmentId, YearMonth.parse(it.month), it.barcode, Money(it.amountCents),
                LocalDate.parse(it.due), it.sentOn?.let(LocalDate::parse), it.cancelled,
            )
        },
        subscriptions = subscriptions.map {
            Subscription(it.merchantKey, it.name, SubscriptionStatus.valueOf(it.status))
        },
        budgets = budgets.map {
            Budget(it.id, it.categoryId, YearMonth.parse(it.month), Money(it.amountCents), it.recurring)
        },
        goals = goals.map {
            Goal(
                it.id, it.name, Money(it.targetCents), it.deadline?.let(LocalDate::parse),
                it.monthlyCents?.let(::Money), it.accountId,
            )
        },
        goalEntries = goalEntries.map {
            GoalEntry(it.id, it.goalId, Money(it.amountCents), LocalDate.parse(it.date))
        },
        receivables = receivables.map {
            Receivable(
                it.id, ReceivableKind.valueOf(it.kind), it.person, it.description, Money(it.amountCents),
                LocalDate.parse(it.since), it.due?.let(LocalDate::parse), it.transactionId, it.writtenOff,
            )
        },
        receivablePayments = receivablePayments.map {
            ReceivablePayment(it.id, it.receivableId, Money(it.amountCents), LocalDate.parse(it.date), it.transactionId)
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
    imports = ledger.imports.map { it.toEntity() },
    importItems = ledger.importItems.map { it.toEntity() },
    slips = ledger.slips.map { it.toEntity() },
    subscriptions = ledger.subscriptions.map { it.toEntity() },
    budgets = ledger.budgets.map { it.toEntity() },
    goals = ledger.goals.map { it.toEntity() },
    goalEntries = ledger.goalEntries.map { it.toEntity() },
    receivables = ledger.receivables.map { it.toEntity() },
    receivablePayments = ledger.receivablePayments.map { it.toEntity() },
)
