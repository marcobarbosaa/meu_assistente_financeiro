package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

@RunWith(AndroidJUnit4::class)
class PlanningRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "planning-test.db"
    private lateinit var db: AppDatabase
    private lateinit var repository: FinanceRepository
    private val month = YearMonth.of(2026, 12)
    private val day = LocalDate.of(2026, 12, 15)

    @Before
    fun open() {
        delete()
        db = openDatabase(context, name)
        repository = FinanceRepository(db, BackupCodec(iterations = 1_000))
    }

    @After
    fun delete() {
        if (::db.isInitialized) db.close()
        context.deleteDatabase(name)
        File(context.noBackupFilesDir, "$name.key").delete()
    }

    private suspend fun current(): Ledger = repository.ledger.first()

    private suspend fun account(free: Boolean = true) = repository.save(
        Account(institutionId = "inter", name = "Conta", openingBalance = Money(10_000), inFreeBalance = free),
    )

    private suspend fun bill() = repository.save(
        Commitment(description = "Internet", amount = Money(1_000), firstDue = day, monthly = true),
    )

    private fun payment(accountId: Long) = Transaction(
        type = TransactionType.EXPENSE,
        amount = Money(1_000),
        date = day,
        description = "Internet",
        accountId = accountId,
    )

    @Test
    fun keepsBillsAccountChoiceAndInstallments() = runBlocking {
        account(free = false)
        val card = repository.save(Card(institutionId = "nubank", name = "Roxo", limit = null, closingDay = 25, dueDay = 5))
        repository.save(
            Transaction(
                type = TransactionType.EXPENSE, amount = Money(3_000), date = day, description = "TV",
                cardId = card, installments = 3, paidInstallments = 1,
            ),
        )
        val id = bill()

        val book = current()

        assertEquals(false, book.accounts.single().inFreeBalance)
        assertEquals(3, book.transactions.single().installments)
        assertEquals(1, book.transactions.single().paidInstallments)
        assertEquals(id, book.commitments.single().id)
    }

    @Test
    fun payingCreatesTheEntryAndSettlesTheMonthOnce() = runBlocking {
        val account = account()
        val id = bill()

        val entry = repository.pay(id, month, payment(account))

        assertEquals(listOf(Settlement(id, month, entry)), current().settlements)
        assertThrows(IllegalStateException::class.java) { runBlocking { repository.pay(id, month, payment(account)) } }
        assertEquals(1, current().transactions.size)
    }

    @Test
    fun deletingThePaymentReopensTheBill() = runBlocking {
        val account = account()
        val id = bill()
        val entry = repository.pay(id, month, payment(account))

        repository.deleteTransaction(entry)

        assertEquals(emptyList<Settlement>(), current().settlements)
    }

    @Test
    fun anEntryCannotPayTwoBills() = runBlocking {
        val account = account()
        val first = bill()
        val second = bill()
        val entry = repository.save(payment(account))
        repository.settle(first, month, entry)

        assertThrows(IllegalStateException::class.java) { runBlocking { repository.settle(second, month, entry) } }
        assertEquals(1, current().settlements.size)
    }

    @Test
    fun aMonthCanBeSettledWithoutAnEntryAndReopened() = runBlocking {
        val id = bill()

        repository.settle(id, month, null)
        assertEquals(listOf(Settlement(id, month)), current().settlements)

        repository.unsettle(id, month)
        assertEquals(emptyList<Settlement>(), current().settlements)
    }

    @Test
    fun deletingABillKeepsTheEntries() = runBlocking {
        val account = account()
        val id = bill()
        repository.pay(id, month, payment(account))

        repository.deleteCommitment(id)

        assertEquals(emptyList<Commitment>(), current().commitments)
        assertEquals(emptyList<Settlement>(), current().settlements)
        assertEquals(1, current().transactions.size)
    }

    @Test
    fun invalidBillsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.save(Commitment(description = " ", amount = Money(1_000), firstDue = day)) }
        }
    }

    @Test
    fun turningThePaymentIntoSomethingElseReopensTheBill() = runBlocking {
        val account = account()
        val id = bill()
        val entry = repository.pay(id, month, payment(account))

        repository.save(payment(account).copy(id = entry, type = TransactionType.INCOME))

        assertEquals(emptyList<Settlement>(), current().settlements)
    }

    @Test
    fun aPayableIsOnlySettledByAnExpense() {
        runBlocking {
            val account = account()
            val id = bill()
            val income = payment(account).copy(type = TransactionType.INCOME)
            val entry = repository.save(income)

            assertThrows(IllegalStateException::class.java) { runBlocking { repository.settle(id, month, entry) } }
            assertThrows(IllegalStateException::class.java) { runBlocking { repository.pay(id, month, income) } }
            assertEquals(emptyList<Settlement>(), current().settlements)
        }
    }

    @Test
    fun turningABillIntoAReceivableForgetsWhatWasSettled() = runBlocking {
        val id = bill()
        repository.settle(id, month, null)

        repository.save(current().commitments.single().copy(kind = CommitmentKind.RECEIVABLE))

        assertEquals(emptyList<Settlement>(), current().settlements)
    }

    @Test
    fun keepsTheInvoiceAPaymentRefersTo() = runBlocking {
        val account = account()
        val card = repository.save(Card(institutionId = "nubank", name = "Roxo", limit = null, closingDay = 25, dueDay = 5))
        repository.save(
            payment(account).copy(type = TransactionType.CARD_PAYMENT, cardId = card, invoice = month),
        )

        assertEquals(month, current().transactions.single().invoice)
    }

    @Test
    fun backupBringsBillsBack() = runBlocking {
        val account = account()
        val id = bill()
        repository.pay(id, month, payment(account))
        val before = current()
        val file = repository.export("senha de teste".toCharArray())
        repository.deleteCommitment(id)

        repository.restore(file, "senha de teste".toCharArray())

        assertEquals(before.commitments, current().commitments)
        assertEquals(before.settlements, current().settlements)
    }
}
