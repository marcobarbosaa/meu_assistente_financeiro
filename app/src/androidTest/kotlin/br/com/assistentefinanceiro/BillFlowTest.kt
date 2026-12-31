package br.com.assistentefinanceiro

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.billing.SlipReading
import br.com.assistentefinanceiro.domain.billing.readSlip
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.reminders.ReminderSettings
import br.com.assistentefinanceiro.reminders.notifyReminders
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Um boleto de R$ 123,45 que vence daqui a dois dias, montado para o teste. */
private fun barcode(): String {
    val factor = ChronoUnit.DAYS.between(LocalDate.of(1997, 10, 7), LocalDate.now().plusDays(2)) - 9000
    val start = "0339"
    val rest = factor.toString() + "12345".padStart(10, '0') + "9".repeat(25)
    return (1..9).map { start + it + rest }.first { readSlip(it, LocalDate.now()) is SlipReading.Read }
}

@RunWith(AndroidJUnit4::class)
class BillFlowTest {
    @get:Rule(order = 0)
    val emptyData = object : ExternalResource() {
        override fun before() {
            assumeEmulator()
            targetContext.deleteSharedPreferences("security")
            targetContext.deleteSharedPreferences("planning")
            targetContext.deleteSharedPreferences("reminders")
            useTestDatabase("bill-flow-test.db")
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

    private fun click(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onLast().performClick()
    }

    private fun ledger() = runBlocking { app.repository.ledger.first() }

    @Test
    fun aPastedLineBecomesABoletoThatStaysUnpaidAfterCopying() {
        click("Planejamento")
        click("Adicionar boleto")
        waitFor("Linha digitável")
        compose.onNodeWithText("Linha digitável").performTextInput(barcode())
        waitFor("Os dígitos conferem")
        compose.onNodeWithText("Quem recebe").performScrollTo().performTextInput("Condomínio")
        compose.onNodeWithText("Salvar boleto").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)

        waitFor("Próximo do vencimento")
        assertEquals(Money(12_345), ledger().slips.single().amount)

        compose.onAllNodesWithText("Condomínio").onFirst().performScrollTo().performClick()
        waitFor("Copiar linha digitável")
        compose.onNodeWithText("Copiar linha digitável").performScrollTo().performClick()
        waitFor("Pagamento em verificação")

        assertNotNull(ledger().slips.single().sentOn)
        assertTrue(ledger().settlements.isEmpty())
    }

    @Test
    fun theCalendarAndTheAlertsShowWhatIsDue() {
        runBlocking {
            app.repository.save(Commitment(description = "Internet", amount = Money(10_000), firstDue = LocalDate.now()))
        }
        click("Planejamento")
        click("Calendário")
        waitFor("Conta a pagar")
        click("Dia")
        waitFor("Internet")

        shell("pm grant ${targetContext.packageName} android.permission.POST_NOTIFICATIONS")
        val manager = targetContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancelAll()
        ReminderSettings(targetContext).enabled = true
        try {
            notifyReminders(targetContext, ledger(), LocalDate.now())
            compose.waitUntil(10_000) { manager.activeNotifications.isNotEmpty() }
            val shown = manager.activeNotifications.single().notification
            assertEquals("Internet", shown.extras.getString("android.title"))
            // Nada vai para a tela bloqueada.
            assertEquals(Notification.VISIBILITY_SECRET, shown.visibility)

            manager.cancelAll()
            compose.waitUntil(10_000) { manager.activeNotifications.isEmpty() }
            notifyReminders(targetContext, ledger(), LocalDate.now())
            Thread.sleep(500)
            assertTrue(manager.activeNotifications.isEmpty())
        } finally {
            ReminderSettings(targetContext).enabled = false
            manager.cancelAll()
        }
    }
}
