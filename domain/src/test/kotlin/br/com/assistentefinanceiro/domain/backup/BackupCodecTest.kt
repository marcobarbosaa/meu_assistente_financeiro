package br.com.assistentefinanceiro.domain.backup

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.ledger.capture
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.Budget
import br.com.assistentefinanceiro.domain.model.Goal
import br.com.assistentefinanceiro.domain.model.GoalEntry
import br.com.assistentefinanceiro.domain.model.Receivable
import br.com.assistentefinanceiro.domain.model.ReceivableKind
import br.com.assistentefinanceiro.domain.model.ReceivablePayment
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Subscription
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
import br.com.assistentefinanceiro.domain.model.ImportBatch
import br.com.assistentefinanceiro.domain.model.ImportItem
import br.com.assistentefinanceiro.domain.model.Settlement
import br.com.assistentefinanceiro.domain.today
import br.com.assistentefinanceiro.domain.model.HistoryEntry
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.money.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.YearMonth

class BackupCodecTest {
    private val password = "senha correta".toCharArray()
    private val split = expense(id = 1, categoryId = null, description = "Drogaria Segredo")
        .copy(splits = listOf(Split(1, Money(400)), Split(null, Money(600))), notes = "nota")
    private val data = BackupData(ledger(split), listOf(HistoryEntry(1, 1_000L, "Valor", "a", "b")))

    // Poucas iterações só para o teste não demorar; o formato grava o número usado.
    private val codec = BackupCodec(iterations = 1_000)

    @Test
    fun `restores exactly what was saved`() {
        assertEquals(data, codec.decrypt(codec.encrypt(data, password), password))
    }

    @Test
    fun `file does not contain readable data and differs every time`() {
        val first = codec.encrypt(data, password)
        val second = codec.encrypt(data, password)

        assertFalse(String(first, Charsets.ISO_8859_1).contains("Drogaria"))
        assertFalse(first.contentEquals(second))
    }

    private fun problem(bytes: ByteArray, key: CharArray = password) =
        assertThrows(BackupException::class.java) { codec.decrypt(bytes, key) }.problem

    @Test
    fun `wrong password and damaged content are refused`() {
        val file = codec.encrypt(data, password)

        assertEquals(BackupProblem.PASSWORD_OR_DAMAGED, problem(file, "outra".toCharArray()))
        assertEquals(BackupProblem.PASSWORD_OR_DAMAGED, problem(file.copyOf().also { it[it.lastIndex]++ }))
        assertEquals(BackupProblem.PASSWORD_OR_DAMAGED, problem(file.copyOf(file.size - 5)))
        assertEquals(BackupProblem.NOT_A_BACKUP, problem("qualquer coisa".toByteArray()))
        assertEquals(BackupProblem.NOT_A_BACKUP, problem(ByteArray(0)))
    }

    @Test
    fun `a newer format is reported as such`() {
        val file = codec.encrypt(data, password).also { it[4] = 99 }

        assertEquals(BackupProblem.NEWER_VERSION, problem(file))
    }

    @Test
    fun `an absurd iteration count is refused without hanging`() {
        val file = codec.encrypt(data, password).also { for (i in 5..8) it[i] = 0x7f }

        assertEquals(BackupProblem.PASSWORD_OR_DAMAGED, problem(file))
    }

    @Test
    fun `inconsistent content is refused`() {
        val orphan = BackupData(ledger(expense(id = 1, accountId = 99)), emptyList())
        val twice = BackupData(ledger(expense(id = 1), expense(id = 1)), emptyList())

        assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(orphan, password)))
        assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(twice, password)))
    }

    @Test
    fun `captured evidence goes and comes back`() {
        val book = ledger(expense(id = 1))
        val withCaptures = BackupData(
            book.copy(captures = listOf(capture(id = 1).copy(transactionId = 1), capture(id = 2))),
            emptyList(),
        )

        assertEquals(withCaptures, codec.decrypt(codec.encrypt(withCaptures, password), password))
    }

    @Test
    fun `evidence pointing nowhere is refused`() {
        val broken = BackupData(ledger().copy(captures = listOf(capture().copy(transactionId = 9))), emptyList())

        assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(broken, password)))
    }

    @Test
    fun `bills, settlements and installments go and come back`() {
        val purchase = expense(id = 1, accountId = null, cardId = 1).copy(installments = 3, paidInstallments = 1)
        val book = ledger(purchase).copy(
            commitments = listOf(bill(id = 1)),
            settlements = listOf(Settlement(1, YearMonth.of(2026, 12), 1)),
        )
        val data = BackupData(book, emptyList())

        assertEquals(data, codec.decrypt(codec.encrypt(data, password), password))
    }

    @Test
    fun `bills that the app would not accept are refused`() {
        val orphan = ledger().copy(settlements = listOf(Settlement(9, YearMonth.of(2026, 12))))
        val noEntry = ledger().copy(
            commitments = listOf(bill(id = 1)),
            settlements = listOf(Settlement(1, YearMonth.of(2026, 12), 9)),
        )
        val negative = ledger().copy(commitments = listOf(bill(id = 1).copy(amount = Money(-1))))
        val twice = ledger().copy(commitments = listOf(bill(id = 1), bill(id = 1)))

        for (bad in listOf(orphan, noEntry, negative, twice)) {
            assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(BackupData(bad, emptyList()), password)))
        }
    }

    @Test
    fun `cards with impossible days are refused`() {
        val base = ledger()
        val broken = base.copy(cards = base.cards.map { it.copy(closingDay = 0) })

        assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(BackupData(broken, emptyList()), password)))
    }

    @Test
    fun `imports go and come back, and dangling ones are refused`() {
        val book = ledger(expense(id = 1))
        val batch = ImportBatch(id = 1, importedAt = 5, fileName = "a.ofx", accountId = 1)
        val item = ImportItem(1, 1, "id:x", created = true)
        val data = BackupData(book.copy(imports = listOf(batch), importItems = listOf(item)), emptyList())

        assertEquals(data, codec.decrypt(codec.encrypt(data, password), password))

        val bad = listOf(
            book.copy(importItems = listOf(item)),
            book.copy(imports = listOf(batch), importItems = listOf(item.copy(transactionId = 9))),
            book.copy(imports = listOf(batch.copy(accountId = 9))),
            book.copy(imports = listOf(batch), importItems = listOf(item, item)),
        )
        for (broken in bad) {
            assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(BackupData(broken, emptyList()), password)))
        }
    }

    private fun bill(id: Long) =
        Commitment(id = id, description = "Internet", amount = Money(10_000), firstDue = today, monthly = true)

    @Test
    fun `boletos and recurrence answers travel with the backup, and broken ones are refused`() {
        val slip = BillSlip(1, YearMonth.from(today), "1".repeat(44), Money(100), today)
        val subscription = Subscription("streaming", "Streaming", SubscriptionStatus.ACTIVE)
        val book = ledger().copy(commitments = listOf(bill(1)), slips = listOf(slip), subscriptions = listOf(subscription))

        assertEquals(book, codec.decrypt(codec.encrypt(BackupData(book, emptyList()), password), password).ledger)

        for (broken in listOf(
            book.copy(commitments = emptyList()),
            book.copy(slips = listOf(slip, slip.copy(month = slip.month.plusMonths(1)))),
            book.copy(slips = listOf(slip, slip.copy(barcode = "2".repeat(44)))),
            book.copy(slips = listOf(slip.copy(barcode = "1".repeat(43)))),
            book.copy(slips = listOf(slip.copy(amount = Money(0)))),
            book.copy(subscriptions = listOf(subscription, subscription)),
        )) {
            assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(BackupData(broken, emptyList()), password)))
        }
    }

    @Test
    fun `keeps planning data and refuses what the database would not take`() {
        val budget = Budget(1, 1, YearMonth.of(2026, 12), Money(10_000))
        val goal = Goal(1, "Viagem", Money(100_000), accountId = 1)
        val saved = GoalEntry(1, 1, Money(5_000), today)
        val debt = Receivable(1, ReceivableKind.SPLIT, "Ana", amount = Money(500), since = today, transactionId = 1)
        val paid = ReceivablePayment(1, 1, Money(500), today, transactionId = 1)
        val book = ledger(split).copy(
            budgets = listOf(budget), goals = listOf(goal), goalEntries = listOf(saved),
            receivables = listOf(debt), receivablePayments = listOf(paid),
        )

        assertEquals(book, codec.decrypt(codec.encrypt(BackupData(book, emptyList()), password), password).ledger)

        for (broken in listOf(
            book.copy(budgets = listOf(budget, budget.copy(id = 2))),
            book.copy(budgets = listOf(budget.copy(categoryId = 99))),
            book.copy(budgets = listOf(budget.copy(amount = Money(-1)))),
            book.copy(goals = listOf(goal.copy(accountId = 99))),
            book.copy(goals = emptyList()),
            book.copy(goals = listOf(goal.copy(target = Money(0)))),
            book.copy(receivables = emptyList()),
            book.copy(receivables = listOf(debt.copy(transactionId = 99))),
            book.copy(receivablePayments = listOf(paid, paid.copy(id = 2))),
            book.copy(receivablePayments = listOf(paid.copy(amount = Money(0)))),
        )) {
            assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(BackupData(broken, emptyList()), password)))
        }
    }

    @Test
    fun `a backup made by the previous version still restores`() {
        val old = checkNotNull(javaClass.getResourceAsStream("/backup-v1.afbk")).readBytes()

        val restored = codec.decrypt(old, password)

        assertEquals(1, restored.ledger.transactions.size)
        assertEquals(1, restored.history.size)
        assertEquals(emptyList<Any>(), restored.ledger.captures)
    }

    @Test
    fun `values that would overflow the sums are refused`() {
        val huge = Money(9_000_000_000_000_000_000)
        val base = ledger()
        val account = BackupData(base.copy(accounts = base.accounts.map { it.copy(openingBalance = huge) }), emptyList())
        val card = BackupData(base.copy(cards = base.cards.map { it.copy(limit = huge) }), emptyList())
        val entry = BackupData(ledger(expense(id = 1, cents = huge.cents)), emptyList())

        for (bad in listOf(account, card, entry)) {
            assertEquals(BackupProblem.INVALID_CONTENT, problem(codec.encrypt(bad, password)))
        }    }
}
