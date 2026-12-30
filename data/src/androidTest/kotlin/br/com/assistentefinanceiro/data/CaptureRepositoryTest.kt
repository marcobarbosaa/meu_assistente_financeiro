package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class CaptureRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "capture-test.db"
    private lateinit var db: AppDatabase
    private lateinit var repository: FinanceRepository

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

    private suspend fun account() =
        repository.save(Account(institutionId = "inter", name = "Conta", openingBalance = Money(10_000)))

    private fun capture(at: Long = 1_000_000) = CaptureRecord(
        institutionId = "inter",
        receivedAt = at,
        postedWhen = at,
        date = LocalDate.of(2026, 12, 15),
        text = "Compra de R$ 10,00",
        amount = Money(1_000),
        suggestedType = TransactionType.EXPENSE,
        onCard = false,
        key = "chave-$at",
    )

    private fun expense(accountId: Long) = Transaction(
        type = TransactionType.EXPENSE,
        amount = Money(1_000),
        date = LocalDate.of(2026, 12, 15),
        description = "Mercado",
        accountId = accountId,
        origin = Origin.NOTIFICATION,
    )

    @Test
    fun theSameNotificationIsStoredOnce() = runBlocking {
        assertTrue(repository.addCapture(capture()))
        assertFalse(repository.addCapture(capture()))

        assertEquals(1, current().captures.size)
    }

    @Test
    fun confirmingCreatesOneTransactionAndOnlyOnce() = runBlocking {
        val account = account()
        repository.addCapture(capture())
        val id = current().captures.single().id

        val saved = repository.confirmCapture(listOf(id), expense(account))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.confirmCapture(listOf(id), expense(account)) }
        }

        assertEquals(listOf(saved), current().transactions.map { it.id })
        assertEquals(saved, current().captures.single().transactionId)
        assertEquals(Origin.NOTIFICATION, current().transactions.single().origin)
    }

    @Test
    fun anInvalidConfirmationChangesNothing() = runBlocking {
        repository.addCapture(capture())
        val id = current().captures.single().id

        assertThrows(InvalidTransactionException::class.java) {
            runBlocking { repository.confirmCapture(listOf(id), expense(accountId = 99)) }
        }

        assertTrue(current().captures.single().pending)
        assertTrue(current().transactions.isEmpty())
    }

    @Test
    fun linkingToAnExistingTransactionCreatesNothing() = runBlocking {
        val manual = repository.save(expense(account()))
        repository.addCapture(capture())

        repository.linkCapture(current().captures.single().id, manual)

        assertEquals(1, current().transactions.size)
        assertEquals(manual, current().captures.single().transactionId)
    }

    @Test
    fun aRegisteredExpenseBecomesATransferWithHistory() = runBlocking {
        val from = account()
        val to = repository.save(Account(institutionId = "picpay", name = "PicPay", openingBalance = Money(0)))
        val id = repository.save(expense(from))
        repository.addCapture(capture().copy(institutionId = "picpay", suggestedType = TransactionType.INCOME))
        val merged = current().transactions.single()
            .copy(type = TransactionType.TRANSFER, toAccountId = to, categoryId = null)

        repository.confirmCapture(listOf(current().captures.single().id), merged)

        assertEquals(listOf(merged), current().transactions)
        assertEquals(id, current().captures.single().transactionId)
        assertTrue(repository.history(id).any { it.field == "Tipo" })
    }

    @Test
    fun deletingTheTransactionBringsTheCaptureBack() = runBlocking {
        val account = account()
        repository.addCapture(capture())
        val saved = repository.confirmCapture(listOf(current().captures.single().id), expense(account))

        repository.deleteTransaction(saved)

        assertTrue(current().captures.single().pending)
    }

    @Test
    fun ignoredCapturesLeaveTheQueue() = runBlocking {
        repository.addCapture(capture())

        repository.ignoreCapture(current().captures.single().id)

        assertFalse(current().captures.single().pending)
        assertFalse(repository.addCapture(capture()))
    }

    @Test
    fun backupKeepsCapturesAndTheirLinks() = runBlocking {
        val account = account()
        repository.addCapture(capture())
        repository.addCapture(capture(at = 2_000_000))
        repository.confirmCapture(listOf(current().captures.first().id), expense(account))
        val before = current()
        val file = repository.export("senha correta".toCharArray())
        repository.ignoreCapture(before.captures.last().id)

        repository.restore(file, "senha correta".toCharArray())

        assertEquals(before, current())
    }
}
