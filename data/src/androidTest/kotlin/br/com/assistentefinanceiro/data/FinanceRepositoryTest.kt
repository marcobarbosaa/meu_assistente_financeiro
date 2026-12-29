package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.backup.BackupException
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Category
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class FinanceRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "repository-test.db"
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

    private suspend fun account(title: String = "Conta") =
        repository.save(Account(institutionId = "inter", name = title, openingBalance = Money(10_000)))

    private fun expense(accountId: Long?, cents: Long = 1_000, categoryId: Long? = null) = Transaction(
        type = TransactionType.EXPENSE,
        amount = Money(cents),
        date = LocalDate.of(2026, 12, 15),
        description = "Mercado",
        accountId = accountId,
        categoryId = categoryId,
    )

    @Test
    fun startsWithTheInitialCategories() = runBlocking {
        val names = current().categories.map { it.name }

        assertEquals(14, names.size)
        assertTrue(names.containsAll(listOf("Alimentação", "Combustível", "Outros")))
    }

    @Test
    fun savesAndReloadsEveryField() = runBlocking {
        val accountId = account()
        val cardId = repository.save(
            Card(institutionId = "nubank", name = "Roxinho", limit = null, closingDay = 25, dueDay = 5),
        )
        val categoryId = repository.save(Category(name = "Pets"))
        val saved = expense(accountId = null, categoryId = null).copy(
            cardId = cardId,
            notes = "ração",
            splits = listOf(Split(categoryId, Money(400)), Split(null, Money(600))),
        )
        val id = repository.save(saved)

        val ledger = current()
        assertEquals(saved.copy(id = id), ledger.transactions.single())
        assertEquals(Money(10_000), ledger.accounts.single().openingBalance)
        assertEquals("Roxinho", ledger.cards.single().name)
    }

    @Test
    fun editingReplacesSplitsAndRecordsHistory() = runBlocking {
        val accountId = account()
        val first = expense(accountId).copy(splits = listOf(Split(1, Money(400)), Split(2, Money(600))))
        val id = repository.save(first)
        assertEquals(emptyList<Any>(), repository.history(id))

        repository.save(first.copy(id = id, amount = Money(2_000), splits = listOf(Split(1, Money(900)), Split(2, Money(1_100)))))

        val stored = current().transactions.single()
        assertEquals(listOf(Money(900), Money(1_100)), stored.splits.map { it.amount })
        assertEquals(listOf("Valor", "Divisão"), repository.history(id).map { it.field })
    }

    @Test
    fun editingAnAccountDoesNotDuplicateIt() = runBlocking {
        val id = account()

        repository.save(Account(id = id, institutionId = "inter", name = "Principal", openingBalance = Money(5)))

        assertEquals(listOf("Principal"), current().accounts.map { it.name })
    }

    @Test
    fun invalidTransactionIsNotSaved() = runBlocking {
        assertThrows(InvalidTransactionException::class.java) {
            runBlocking { repository.save(expense(accountId = 99)) }
        }

        assertEquals(emptyList<Transaction>(), current().transactions)
    }

    @Test
    fun accountAndCardInUseAreNotDeleted() = runBlocking {
        val accountId = account()
        val otherId = account("Outra")
        repository.save(expense(accountId).copy(type = TransactionType.TRANSFER, toAccountId = otherId))

        assertEquals(false, repository.deleteAccount(accountId))
        assertEquals(false, repository.deleteAccount(otherId))
        assertEquals(2, current().accounts.size)
    }

    @Test
    fun deletingACategoryKeepsTheTransactionsWithoutIt() = runBlocking {
        val accountId = account()
        val categoryId = repository.save(Category(name = "Pets"))
        repository.save(expense(accountId, categoryId = categoryId))

        repository.deleteCategory(categoryId)

        assertEquals(null, current().transactions.single().categoryId)
    }

    @Test
    fun deletingATransactionRemovesItsHistory() = runBlocking {
        val accountId = account()
        val id = repository.save(expense(accountId))
        repository.save(expense(accountId, cents = 5).copy(id = id))

        repository.deleteTransaction(id)

        assertEquals(emptyList<Transaction>(), current().transactions)
        assertEquals(emptyList<Any>(), repository.history(id))
    }

    @Test
    fun restoreBringsBackExactlyWhatWasExported() = runBlocking {
        val accountId = account()
        val id = repository.save(expense(accountId, categoryId = 1))
        repository.save(expense(accountId, cents = 2_000, categoryId = 1).copy(id = id))
        val before = current()
        val history = repository.history(id)
        val file = repository.export("senha-boa".toCharArray())

        repository.deleteTransaction(id)
        repository.save(Category(name = "Depois do backup"))
        repository.restore(file, "senha-boa".toCharArray())

        assertEquals(before, current())
        assertEquals(history, repository.history(id))
    }

    @Test
    fun failedRestoreKeepsTheCurrentData() = runBlocking {
        val accountId = account()
        repository.save(expense(accountId))
        val file = repository.export("senha-boa".toCharArray())
        repository.save(expense(accountId, cents = 7))
        val before = current()

        assertThrows(BackupException::class.java) {
            runBlocking { repository.restore(file, "errada".toCharArray()) }
        }

        assertEquals(before, current())
    }
}
