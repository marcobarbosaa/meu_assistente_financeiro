package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.importing.ImportTarget
import br.com.assistentefinanceiro.domain.importing.RowStatus
import br.com.assistentefinanceiro.domain.importing.Statement
import br.com.assistentefinanceiro.domain.importing.StatementRow
import br.com.assistentefinanceiro.domain.importing.planImport
import br.com.assistentefinanceiro.domain.importing.preview
import br.com.assistentefinanceiro.domain.ledger.balanceOf
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.ImportBatch
import br.com.assistentefinanceiro.domain.model.Ledger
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

@RunWith(AndroidJUnit4::class)
class ImportRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "import-test.db"
    private lateinit var db: AppDatabase
    private lateinit var repository: FinanceRepository
    private val today = LocalDate.of(2026, 12, 15)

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

    private suspend fun account(label: String = "Conta") =
        repository.save(Account(institutionId = "inter", name = label, openingBalance = Money(10_000)))

    private fun row(cents: Long, description: String = "Mercado") =
        StatementRow(today.minusDays(1), Money(cents), description)

    private suspend fun import(account: Long, keep: Boolean, vararg rows: StatementRow): Long {
        val book = current()
        val preview = book.preview(Statement(rows.toList()), ImportTarget(accountId = account), today)
        val chosen = preview.indices.filter { preview[it].importable }.toSet()
        return repository.import(
            ImportBatch(importedAt = 1, fileName = "extrato.csv", accountId = account),
            planImport(preview, chosen),
            keep,
            today,
        )
    }

    @Test
    fun importsAndMayKeepTheCurrentBalance() = runBlocking {
        val account = account()

        import(account, keep = true, row(-1_000), row(5_000, "Pix recebido"))

        val book = current()
        assertEquals(2, book.transactions.size)
        assertEquals(Money(10_000), book.balanceOf(account, today))
        assertEquals(Money(-4_000), book.imports.single().openingAdjustment)
    }

    @Test
    fun undoingRemovesTheEntriesAndGivesBackTheOpeningBalance() = runBlocking {
        val account = account()
        val batch = import(account, keep = true, row(-1_000))

        repository.undoImport(batch)

        val book = current()
        assertEquals(emptyList<Transaction>(), book.transactions)
        assertEquals(Money(10_000), book.accounts.single().openingBalance)
        assertEquals(emptyList<ImportBatch>(), book.imports)
    }

    @Test
    fun undoingGivesBackTheEntryThatBecameATransfer() = runBlocking {
        val first = account("Inter")
        val second = account("Outra")
        val income = Transaction(
            type = TransactionType.INCOME, amount = Money(2_000), date = today.minusDays(1),
            description = "Pix", accountId = second,
        )
        val id = repository.save(income)
        val preview = current().preview(Statement(listOf(row(-2_000))), ImportTarget(accountId = first), today)
        assertEquals(RowStatus.OWN_TRANSFER, preview.single().status)
        val batch = repository.import(
            ImportBatch(importedAt = 1, fileName = "a.ofx", accountId = first), planImport(preview, setOf(0)), false, today,
        )
        assertEquals(TransactionType.TRANSFER, current().transactions.single().type)

        repository.undoImport(batch)

        assertEquals(income.copy(id = id), current().transactions.single())
    }

    @Test
    fun theSameRowsCannotBeImportedTwice() {
        runBlocking {
            val account = account()
            val preview = current().preview(Statement(listOf(row(-1_000))), ImportTarget(accountId = account), today)
            val batch = ImportBatch(importedAt = 1, fileName = "a.csv", accountId = account)
            repository.import(batch, planImport(preview, setOf(0)), false, today)

            assertThrows(IllegalStateException::class.java) {
                runBlocking { repository.import(batch, planImport(preview, setOf(0)), false, today) }
            }
            assertEquals(1, current().transactions.size)
        }
    }

    @Test
    fun aDeletedEntryCanBeImportedAgain() = runBlocking {
        val account = account()
        import(account, keep = false, row(-1_000))

        repository.deleteTransaction(current().transactions.single().id)
        import(account, keep = false, row(-1_000))

        assertEquals(1, current().transactions.size)
    }

    @Test
    fun deletingAnEntryGivesBackItsShareOfTheKeptBalance() = runBlocking {
        val account = account()
        val batch = import(account, keep = true, row(-1_000), row(-300, "Padaria"))

        repository.deleteTransaction(current().transactions.first { it.amount == Money(1_000) }.id)

        assertEquals(Money(10_000), current().balanceOf(account, today))
        assertEquals(Money(300), current().imports.single().openingAdjustment)
        repository.undoImport(batch)
        assertEquals(Money(10_000), current().accounts.single().openingBalance)
    }

    @Test
    fun anImportUsedByALaterOneCannotBeUndoneFirst() = runBlocking {
        val account = account()
        val first = import(account, keep = false, row(-1_000))
        val preview = current().preview(
            Statement(listOf(row(-1_000, "Outro texto"))), ImportTarget(accountId = account), today,
        )
        val second = repository.import(
            ImportBatch(importedAt = 2, fileName = "extrato.ofx", accountId = account),
            planImport(preview, emptySet()), false, today,
        )

        assertThrows(IllegalStateException::class.java) { runBlocking { repository.undoImport(first) } }
        assertEquals(1, current().transactions.size)

        repository.undoImport(second)
        repository.undoImport(first)
        assertEquals(emptyList<Transaction>(), current().transactions)
    }

    @Test
    fun backupBringsImportsBack() = runBlocking {
        val account = account()
        import(account, keep = true, row(-1_000))
        val before = current()
        val file = repository.export("senha de teste".toCharArray())
        repository.undoImport(before.imports.single().id)

        repository.restore(file, "senha de teste".toCharArray())

        assertEquals(before.imports, current().imports)
        assertEquals(before.importItems, current().importItems)
    }
}
