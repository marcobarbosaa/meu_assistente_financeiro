package br.com.assistentefinanceiro

import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.assistentefinanceiro.capture.CaptureSettings
import br.com.assistentefinanceiro.domain.capture.BankPackages
import br.com.assistentefinanceiro.domain.capture.DiscardReason
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.Origin
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val LISTENER =
    "br.com.assistentefinanceiro/br.com.assistentefinanceiro.capture.BankNotificationListener"

// O `sh` é necessário para as aspas: executeShellCommand separa o comando em cada espaço.
private fun shell(command: String): String {
    val (output, input) = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommandRw("sh")
    ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write("$command\n".toByteArray()) }
    return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
}

/** As notificações de uma execução anterior continuam na barra e seriam lidas na conexão. */
private fun clearOldNotifications() = shell("cmd notification list").lines()
    .filter { "|capture-" in it }
    .forEach { shell("cmd notification snooze --for 86400000 '$it'") }

@RunWith(AndroidJUnit4::class)
class CaptureFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    companion object {
        @BeforeClass
        @JvmStatic
        fun listen() {
            assumeEmulator()
            targetContext.deleteSharedPreferences("security")
            targetContext.deleteSharedPreferences("capture")
            useTestDatabase("capture-flow-test.db")
            runBlocking {
                app.repository.save(
                    Account(institutionId = "nubank", name = "Conta Captura", openingBalance = Money(10_000)),
                )
            }
            // O shell faz o papel de um banco: é o único pacote que o teste consegue usar.
            app.capturePackages = mapOf("com.android.shell" to Institution.NUBANK)
            clearOldNotifications()
            shell("cmd notification allow_listener $LISTENER")
        }

        @AfterClass
        @JvmStatic
        fun stopListening() {
            shell("cmd notification disallow_listener $LISTENER")
            app.capturePackages = BankPackages
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(20_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text).onLast().performClick()
    }

    @Test
    fun aBankNotificationGoesFromTheListenerToTheBalance() {
        // Marca própria por execução: repetir uma chave adiada deixaria a nova também adiada.
        val run = System.currentTimeMillis()
        shell("cmd notification post -t 'Aviso' capture-test-$run 'Compra de R\$ 12,34 no debito'")
        shell("cmd notification post -t 'Aviso' capture-code-$run 'Seu codigo 482913 para R\$ 1,00'")

        click("1 para revisar")
        click("Registrar")
        waitFor("12,34")
        waitFor("Conta Captura")
        compose.onNodeWithText("Salvar").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitFor("Nada para revisar")

        val ledger = runBlocking { app.repository.ledger.first() }
        assertEquals(1, ledger.captures.size)
        assertEquals(Origin.NOTIFICATION, ledger.transactions.single().origin)
        assertEquals(ledger.transactions.single().id, ledger.captures.single().transactionId)
        assertEquals(1, CaptureSettings(targetContext).discarded(DiscardReason.SENSITIVE))
    }
}
