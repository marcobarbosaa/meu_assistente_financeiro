package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.backup.BackupCodec
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Subscription
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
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
class BillRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "bill-test.db"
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

    private fun slip(barcode: String = "1".repeat(44), commitmentId: Long = 0) =
        BillSlip(commitmentId, month, barcode, Money(11_000), day)

    private val payee = Commitment(description = "Luz", amount = Money(11_000), firstDue = day)

    @Test
    fun aNewBoletoCreatesTheAccountItPays() = runBlocking {
        val id = repository.addBill(payee, slip())

        assertEquals(listOf(id), current().commitments.map { it.id })
        assertEquals(listOf(slip(commitmentId = id)), current().slips)
    }

    @Test
    fun aRepeatedBoletoIsRefusedWithoutCreatingAnything() = runBlocking {
        repository.addBill(payee, slip())

        assertThrows(IllegalStateException::class.java) { runBlocking { repository.addBill(payee, slip()) } }

        assertEquals(1, current().commitments.size)
    }

    @Test
    fun aBoletoCanFillOneMonthOfAForecastAccount() = runBlocking {
        val id = repository.save(payee.copy(amount = Money(10_000), monthly = true, estimated = true))

        repository.addBill(current().commitments.single(), slip(commitmentId = id))

        assertEquals(1, current().commitments.size)
        assertEquals(Money(10_000), current().commitments.single().amount)
        assertEquals(id, current().slips.single().commitmentId)
    }

    @Test
    fun sentAndCancelledAreRememberedAndTheAccountTakesTheBoletoAway() = runBlocking {
        val id = repository.addBill(payee, slip())

        repository.markSent(id, month, day.minusDays(1))
        assertEquals(day.minusDays(1), current().slips.single().sentOn)
        repository.setCancelled(id, month, true)
        assertTrue(current().slips.single().cancelled)
        repository.deleteCommitment(id)
        assertTrue(current().slips.isEmpty())
    }

    @Test
    fun editingAOneTimeAccountMovesItsBoletoAlong() = runBlocking {
        val id = repository.addBill(payee, slip())

        repository.save(payee.copy(id = id, amount = Money(12_000), firstDue = day.plusMonths(1)))

        val moved = current().slips.single()
        assertEquals(month.plusMonths(1), moved.month)
        assertEquals(day.plusMonths(1), moved.due)
        assertEquals(Money(12_000), moved.amount)
    }

    @Test
    fun removingTheBoletoOfAForecastAccountKeepsTheAccount() = runBlocking {
        val id = repository.save(payee.copy(monthly = true))
        repository.addBill(current().commitments.single(), slip(commitmentId = id))

        repository.removeSlip(id, month)

        assertTrue(current().slips.isEmpty())
        assertEquals(1, current().commitments.size)
    }

    @Test
    fun theAnswerAboutARecurrenceIsKeptAndSurvivesTheBackup() = runBlocking {
        val password = "senha de teste".toCharArray()
        repository.addBill(payee, slip())
        repository.save(Subscription("streaming", "Streaming", SubscriptionStatus.IGNORED))
        repository.save(Subscription("streaming", "Streaming", SubscriptionStatus.ACTIVE))
        val before = current()
        val file = repository.export(password)

        repository.forgetSubscription("streaming")
        repository.deleteCommitment(before.commitments.single().id)
        repository.restore(file, password)

        assertEquals(before.slips, current().slips)
        assertEquals(listOf(SubscriptionStatus.ACTIVE), current().subscriptions.map { it.status })
    }

    @Test
    fun linkingAOneTimeAccountAdoptsTheBoletoSoEditingKeepsIt() = runBlocking {
        val id = repository.save(payee.copy(amount = Money(10_000), firstDue = day.minusDays(5), estimated = true))

        repository.addBill(current().commitments.single(), slip(commitmentId = id))
        repository.save(current().commitments.single().copy(description = "IPTU"))

        assertEquals(Money(11_000), current().slips.single().amount)
        assertEquals(day, current().slips.single().due)
        assertEquals(day, current().commitments.single().firstDue)
    }

    @Test
    fun turningAMonthlyAccountIntoOneTimeDoesNotBorrowAnotherMonthsBoleto() = runBlocking {
        val id = repository.save(payee.copy(monthly = true))
        repository.addBill(current().commitments.single(), slip(commitmentId = id))
        repository.setCancelled(id, month, true)

        repository.save(current().commitments.single().copy(monthly = false, firstDue = day.plusMonths(3)))

        assertEquals(month, current().slips.single().month)
        assertEquals(day, current().slips.single().due)
    }

    @Test
    fun anAccountWithBoletosDoesNotBecomeAReceivable() = runBlocking {
        val id = repository.addBill(payee, slip())

        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.save(payee.copy(id = id, kind = CommitmentKind.RECEIVABLE)) }
        }

        assertEquals(1, current().slips.size)
    }

    @Test
    fun copyingAgainKeepsTheFirstDay() = runBlocking {
        val id = repository.addBill(payee, slip())

        repository.markSent(id, month, day.minusDays(9))
        repository.markSent(id, month, day)

        assertEquals(day.minusDays(9), current().slips.single().sentOn)
    }
}
