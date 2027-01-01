package br.com.assistentefinanceiro

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.PlanningOptions
import br.com.assistentefinanceiro.domain.planning.freeBalance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.time.LocalDate

/** Orçamento, meta e valor a receber, do cadastro ao efeito nos números. */
@RunWith(AndroidJUnit4::class)
class BudgetFlowTest {
    @get:Rule(order = 0)
    val emptyData = object : ExternalResource() {
        override fun before() {
            assumeEmulator()
            targetContext.deleteSharedPreferences("security")
            targetContext.deleteSharedPreferences("planning")
            targetContext.deleteSharedPreferences("reminders")
            useTestDatabase("budget-flow-test.db")
            runBlocking {
                app.repository.save(Account(institutionId = "inter", name = "Conta", openingBalance = Money(100_000)))
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Pela ação de semântica: vale também para o que está fora da área visível. */
    private fun click(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onLast().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun type(label: String, value: String) {
        waitFor(label)
        compose.onNodeWithText(label).performScrollTo().performTextInput(value)
    }

    private fun ledger() = runBlocking { app.repository.ledger.first() }

    private fun free() = ledger().freeBalance(LocalDate.now(), PlanningOptions()).free

    @Test
    fun aBudgetAndAGoalAreCreatedAndTheReserveLeavesTheFreeBalance() {
        click("Planejamento")
        click("Orçamentos")
        click("Novo orçamento")
        type("Valor por mês (R$)", "500")
        click("Salvar")
        waitFor("Restam R$ 500,00")
        assertEquals(Money(50_000), ledger().budgets.single().amount)

        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        click("Metas")
        click("Nova meta")
        type("Nome", "Viagem")
        type("Valor desejado (R$)", "1000")
        click("Salvar")
        waitFor("de R$ 1.000,00")
        click("Viagem")
        type("Valor (R$)", "250")
        click("Guardar")
        waitFor("Histórico")

        assertEquals(Money(25_000), ledger().goalEntries.single().amount)
        assertEquals(Money(75_000), free())
    }

    @Test
    fun moneyOwedComesBackAsARefund() {
        click("Planejamento")
        click("Valores a receber")
        click("Adicionar")
        type("Quem deve", "Ana")
        type("Valor que devem (R$)", "80")
        click("Salvar")
        waitFor("Total a receber")
        click("Ana")
        click("Registrar recebimento")
        click("Salvar")
        waitFor("Recebimentos")

        val book = ledger()
        assertEquals(TransactionType.REFUND, book.transactions.single().type)
        assertEquals(book.transactions.single().id, book.receivablePayments.single().transactionId)
        assertEquals(Money(108_000), free())
    }
}
