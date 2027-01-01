package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Budget
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Goal
import br.com.assistentefinanceiro.domain.model.GoalEntry
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.ReceivableKind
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
import java.time.YearMonth

@RunWith(AndroidJUnit4::class)
class BudgetRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "budget-test.db"
    private lateinit var db: AppDatabase
    private lateinit var repository: FinanceRepository
    private val day = LocalDate.of(2026, 12, 20)
    private val month = YearMonth.of(2026, 12)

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
        repository.save(Account(institutionId = "inter", name = "Conta", openingBalance = Money(0)))

    private val debt = Receivable(kind = ReceivableKind.LOAN, person = "Ana", amount = Money(10_000), since = day)

    private fun refund(accountId: Long, cents: Long = 10_000) = Transaction(
        type = TransactionType.REFUND, amount = Money(cents), date = day, description = "Ana", accountId = accountId,
    )

    @Test
    fun oneBudgetPerCategoryAndMonthAndItGoesWithTheCategory() = runBlocking {
        val category = current().categories.first().id
        repository.save(Budget(categoryId = category, month = month, amount = Money(100)))
        repository.save(Budget(categoryId = category, month = month, amount = Money(200)))
        repository.save(Budget(categoryId = null, month = month, amount = Money(300)))

        assertEquals(listOf(Money(200), Money(300)), current().budgets.map { it.amount })

        repository.deleteCategory(category)

        assertEquals(listOf(Money(300)), current().budgets.map { it.amount })
    }

    @Test
    fun aGoalNeverGoesNegativeAndOutlivesItsAccount() = runBlocking {
        val accountId = account()
        val goal = repository.save(Goal(name = "Viagem", target = Money(100_000), accountId = accountId))
        repository.add(GoalEntry(goalId = goal, amount = Money(500), date = day))
        repository.add(GoalEntry(goalId = goal, amount = Money(-400), date = day))

        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.add(GoalEntry(goalId = goal, amount = Money(-101), date = day)) }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.deleteGoalEntry(current().goalEntries.first().id) }
        }

        assertTrue(repository.deleteAccount(accountId))
        assertEquals(null, current().goals.single().accountId)

        repository.deleteGoal(goal)
        assertTrue(current().goalEntries.isEmpty())
    }

    @Test
    fun receivingWritesTheTransactionAndDeletingItReopensTheDebt() = runBlocking {
        val accountId = account()
        val id = repository.save(debt)

        val transactionId = repository.receive(id, refund(accountId))

        assertEquals(transactionId, current().receivablePayments.single().transactionId)
        repository.deleteTransaction(transactionId)
        assertTrue(current().receivablePayments.isEmpty())
    }

    @Test
    fun aPaymentThatBecomesAnExpenseIsDropped() = runBlocking {
        val accountId = account()
        val id = repository.save(debt)
        val transactionId = repository.receive(id, refund(accountId))

        repository.save(refund(accountId).copy(id = transactionId, type = TransactionType.EXPENSE))

        assertTrue(current().receivablePayments.isEmpty())
    }

    @Test
    fun refusesWhatDoesNotFitTheDebt() = runBlocking<Unit> {
        val accountId = account()
        val id = repository.save(debt)

        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.receive(id, refund(accountId, 10_001)) }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.receive(id, refund(accountId).copy(type = TransactionType.INCOME)) }
        }
        assertTrue(current().transactions.isEmpty())

        repository.receive(id, refund(accountId, 4_000))

        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.save(current().receivables.single().copy(amount = Money(3_999))) }
        }
    }

    @Test
    fun oneTransactionDoesNotPayADebtAndABill() = runBlocking<Unit> {
        val accountId = account()
        val income = repository.save(
            Transaction(type = TransactionType.INCOME, amount = Money(10_000), date = day, description = "Aluguel", accountId = accountId),
        )
        val id = repository.save(debt.copy(kind = ReceivableKind.EXPECTED))
        val bill = repository.save(
            Commitment(kind = CommitmentKind.RECEIVABLE, description = "Aluguel", amount = Money(10_000), firstDue = day),
        )
        repository.markReceived(id, income, day)

        assertThrows(IllegalStateException::class.java) { runBlocking { repository.settle(bill, month, income) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { repository.markReceived(id, income, day) } }

        repository.removePayment(current().receivablePayments.single().id)
        repository.settle(bill, month, income)
        assertThrows(IllegalStateException::class.java) { runBlocking { repository.markReceived(id, income, day) } }
    }

    @Test
    fun anIncomeLinkedToALoanBecomesARefund() = runBlocking {
        val accountId = account()
        val income = repository.save(
            Transaction(type = TransactionType.INCOME, amount = Money(4_000), date = day, description = "Pix", accountId = accountId),
        )
        val id = repository.save(debt)

        repository.markReceived(id, income, day)

        assertEquals(TransactionType.REFUND, current().transactions.single().type)
        assertEquals(income, current().receivablePayments.single().transactionId)
    }

    @Test
    fun aDebtStaysEditableAfterItsEntryGrows() = runBlocking {
        val accountId = account()
        val id = repository.save(debt)
        val entry = repository.receive(id, refund(accountId))
        repository.save(refund(accountId, 10_500).copy(id = entry))

        repository.save(current().receivables.single().copy(person = "Ana Maria"))

        assertEquals("Ana Maria", current().receivables.single().person)
    }

    @Test
    fun planningSurvivesBackupAndRestore() = runBlocking {
        val accountId = account()
        repository.save(Budget(categoryId = null, month = month, amount = Money(300)))
        val goal = repository.save(Goal(name = "Viagem", target = Money(100), deadline = day, monthly = Money(10)))
        repository.add(GoalEntry(goalId = goal, amount = Money(5), date = day))
        val id = repository.save(debt)
        repository.receive(id, refund(accountId, 4_000))
        val before = current()
        val password = "senha de teste".toCharArray()
        val file = repository.export(password)

        repository.deleteGoal(goal)
        repository.deleteReceivable(id)
        repository.restore(file, password)

        assertEquals(before, current())
    }
}
