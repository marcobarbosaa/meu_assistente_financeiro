package br.com.assistentefinanceiro

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/** O que a tela afirma precisa bater com o que o app faz. */
@RunWith(AndroidJUnit4::class)
class ScreenTextTest {
    @get:Rule(order = 0)
    val emptyData = object : ExternalResource() {
        override fun before() {
            assumeEmulator()
            targetContext.deleteSharedPreferences("security")
            targetContext.deleteSharedPreferences("capture")
            useTestDatabase("screen-text-test.db")
            shell("cmd notification disallow_listener $LISTENER")
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun count(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    private fun waitFor(text: String) = compose.waitUntil(20_000) { count(text) > 0 }

    private fun click(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onLast().performClick()
    }

    @Test
    fun aRefundSaysTheMoneyComesIn() {
        runBlocking {
            app.repository.save(Account(institutionId = "nubank", name = "Conta", openingBalance = Money(10_000)))
        }

        click("Registrar")
        click("Despesa")
        click("Estorno")

        waitFor("Entrou em")
        compose.waitUntil(5_000) { count("Saiu de") == 0 }
    }

    @Test
    fun withoutAccessNoBankIsShownAsCapturing() {
        click("Ajustes")
        click("Captura de notificações")
        waitFor("Acesso não concedido")

        compose.waitUntil(5_000) { count("Aguardando acesso") == 3 && count("Capturando") == 0 }
    }
}
