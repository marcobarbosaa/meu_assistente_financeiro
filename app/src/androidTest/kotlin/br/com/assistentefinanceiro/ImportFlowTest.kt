package br.com.assistentefinanceiro

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.assistentefinanceiro.domain.ledger.balanceOf
import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.money.Money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ImportFlowTest {
    @get:Rule(order = 0)
    val emptyData = object : ExternalResource() {
        override fun before() {
            assumeEmulator()
            targetContext.deleteSharedPreferences("security")
            useTestDatabase("import-flow-test.db")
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

    private fun balance() = ledger().balanceOf(ledger().accounts.single().id, LocalDate.now())

    // O seletor do sistema fica de fora: o arquivo entra pelo mesmo caminho que ele usaria.
    private fun pick(content: String) {
        val file = File(targetContext.cacheDir, "extrato.csv").apply { writeText(content) }
        compose.runOnUiThread {
            androidx.lifecycle.ViewModelProvider(compose.activity)[MainViewModel::class.java]
                .readStatement(android.net.Uri.fromFile(file))
        }
    }

    @Test
    fun importsAfterTheBalanceChoiceAndCanBeUndone() {
        click("Ajustes")
        click("Importar extrato ou fatura")
        pick("Data,Valor,Identificador,Descrição\n01/12/2026,-25.00,a,Mercado\n")
        waitFor("Manter R\$ 1.000,00")

        compose.onAllNodesWithText("Manter R\$ 1.000,00", substring = true).onLast().performScrollTo().performClick()
        click("Importar 1")
        waitFor("1 criado")
        assertEquals(1, ledger().transactions.size)
        assertEquals(Money(100_000), balance())

        click("extrato.csv")
        click("Desfazer")
        compose.waitUntil(20_000) { ledger().transactions.isEmpty() }
        assertEquals(Money(100_000), balance())
    }
}
