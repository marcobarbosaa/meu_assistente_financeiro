package br.com.assistentefinanceiro

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ReviewFlowTest {
    // Antes da tela abrir, para ela já nascer com o banco vazio do teste.
    @get:Rule(order = 0)
    val emptyData = object : ExternalResource() {
        override fun before() {
            assumeEmulator()
            targetContext.deleteSharedPreferences("security")
            useTestDatabase("review-flow-test.db")
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text, substring = true).onLast().performClick()
    }

    private fun save() {
        compose.onAllNodesWithText("Salvar").onLast().performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun ledger() = runBlocking { app.repository.ledger.first() }

    private fun account(institution: String, name: String): Long = runBlocking {
        app.repository.save(Account(institutionId = institution, name = name, openingBalance = Money(10_000)))
    }

    private fun capture(type: TransactionType?) = runBlocking {
        app.repository.addCapture(
            CaptureRecord(
                institutionId = "nubank",
                receivedAt = System.currentTimeMillis(),
                postedWhen = System.currentTimeMillis(),
                date = LocalDate.now(),
                text = "Movimento de R$ 50,00",
                amount = Money(5_000),
                suggestedType = type,
                onCard = false,
            ),
        )
    }

    @Test
    fun anUnknownTypeHasToBeChosen() {
        account("nubank", "Conta Nubank")
        capture(type = null)

        click("1 para revisar")
        click("Registrar")
        waitFor("Confirmar captura")
        save()

        waitFor("Escolha o tipo.")
        assertEquals(emptyList<Transaction>(), ledger().transactions)
    }

    @Test
    fun theOtherSideOfAnOwnTransferIsJoinedInsteadOfCountedAsIncome() {
        val from = account("picpay", "Conta PicPay")
        account("nubank", "Conta Nubank")
        runBlocking {
            app.repository.save(
                Transaction(
                    type = TransactionType.EXPENSE,
                    amount = Money(5_000),
                    date = LocalDate.now(),
                    description = "Saída",
                    accountId = from,
                ),
            )
        }
        capture(type = TransactionType.INCOME)

        click("1 para revisar")
        click("É uma transferência")
        waitFor("Confirmar captura")
        save()
        waitFor("Nada para revisar")

        val joined = ledger().transactions.single()
        assertEquals(TransactionType.TRANSFER, joined.type)
        assertEquals(joined.id, ledger().captures.single().transactionId)
    }
}
