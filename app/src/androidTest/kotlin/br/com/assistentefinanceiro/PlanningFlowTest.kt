package br.com.assistentefinanceiro

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.ledger.invoiceMonthOf
import br.com.assistentefinanceiro.domain.ledger.suggestedInvoice
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.PlanningOptions
import br.com.assistentefinanceiro.domain.planning.freeBalance
import br.com.assistentefinanceiro.ui.invoiceName
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@RunWith(AndroidJUnit4::class)
class PlanningFlowTest {
    @get:Rule(order = 0)
    val emptyData = object : ExternalResource() {
        override fun before() {
            assumeEmulator()
            targetContext.deleteSharedPreferences("security")
            targetContext.deleteSharedPreferences("planning")
            useTestDatabase("planning-flow-test.db")
            runBlocking {
                app.repository.save(Account(institutionId = "inter", name = "Conta", openingBalance = Money(100_000)))
                app.repository.save(Card(institutionId = "nubank", name = "Roxo", limit = null, closingDay = 25, dueDay = 5))
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onLast().performClick()
    }

    private fun type(label: String, value: String) {
        waitFor(label)
        compose.onNodeWithText(label).performScrollTo().performTextInput(value)
    }

    private fun save() {
        compose.onAllNodesWithText("Salvar").onLast().performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun ledger() = runBlocking { app.repository.ledger.first() }

    // Fim do mês, o período de quem ainda não informou o salário.
    private fun free() = ledger().freeBalance(LocalDate.now(), PlanningOptions()).free

    @Test
    fun payingABillDoesNotCountItTwice() {
        runBlocking {
            app.repository.save(Commitment(description = "Internet", amount = Money(10_000), firstDue = LocalDate.now()))
        }
        waitFor("R\$ 900,00")

        click("Planejamento")
        // A linha do vencimento; "Internet" também aparece em "Cadastradas".
        click("Vence ${LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM"))}")
        click("Registrar pagamento")
        waitFor("100,00")
        save()
        waitFor("Este vencimento já foi resolvido.")

        assertEquals(1, ledger().settlements.size)
        assertEquals(Money(90_000), free())
    }

    @Test
    fun anInstallmentPurchaseShowsInTheInvoiceAndOnlyTheOpenOneCounts() {
        click("Registrar")
        type("Valor (R$)", "300,00")
        click("Conta")
        click("Cartão Roxo")
        type("Parcelas", "3")
        save()
        waitFor("Parcelas em faturas futuras, fora desta conta: R\$\u00A0200,00")
        assertEquals(Money(90_000), free())

        compose.onNodeWithText("Roxo").performScrollTo().performClick()
        waitFor("Em aberto no cartão")
        click("Pagar fatura")
        // A sugestão depende do dia; o teste escolhe a fatura aberta.
        val card = ledger().cards.single()
        click(invoiceName(ledger().suggestedInvoice(card, LocalDate.now())))
        click(invoiceName(card.invoiceMonthOf(LocalDate.now())))
        compose.onNodeWithText("Valor (R\$)").performScrollTo().performTextReplacement("100,00")
        save()
        waitFor("Pagas")
        // O dinheiro saiu da conta e a fatura deixou de ser descontada: o livre não muda.
        assertEquals(Money(90_000), free())
    }
}
