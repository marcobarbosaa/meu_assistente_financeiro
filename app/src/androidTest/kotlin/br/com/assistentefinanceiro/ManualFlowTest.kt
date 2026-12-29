package br.com.assistentefinanceiro

import android.os.Build
import android.view.WindowManager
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
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.assistentefinanceiro.domain.model.Category
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ManualFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    companion object {
        @BeforeClass
        @JvmStatic
        fun startEmpty() {
            // O teste apaga os dados do app: nunca num aparelho de verdade.
            assumeTrue(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            context.deleteSharedPreferences("security")
            context.deleteDatabase("assistant.db")
            File(context.noBackupFilesDir, "assistant.db.key").delete()
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(15_000) {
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

    // Ação de acessibilidade, para o teclado que ainda está subindo não engolir o toque.
    private fun save() {
        compose.onNodeWithText("Salvar").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun accountAndExpenseUpdateTheBalance() {
        click("Adicionar conta")
        type("Nome", "Conta Teste")
        type("Saldo inicial (R$)", "1.000,00")
        save()
        waitFor("R\$ 1.000,00")

        click("Registrar")
        type("Valor (R$)", "52,90")
        type("Descrição", "Mercado Teste")
        // O que foi digitado sobrevive à recriação da tela (girar o aparelho).
        compose.activityRule.scenario.recreate()
        waitFor("52,90")
        waitFor("Mercado Teste")
        save()
        waitFor("R\$ 947,10")

        compose.onNodeWithText("Mercado Teste").performScrollTo().performClick()
        waitFor("Excluir")
        compose.onNodeWithText("52,90").performTextReplacement("60,00")
        save()
        waitFor("R\$ 940,00")

        compose.onNodeWithText("Mercado Teste").performScrollTo().performClick()
        waitFor("Valor: R\$ 52,90 → R\$ 60,00")
        compose.onNodeWithText("Excluir").performScrollTo().performClick()
        waitFor("Excluir lançamento?")
        compose.onAllNodesWithText("Excluir").onLast().performClick()
        waitFor("R\$ 1.000,00")

        compose.activityRule.scenario.onActivity {
            assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
    }

    @Test
    fun deletingACategoryAsksFirst() {
        click("Ajustes")
        click("Categorias")
        compose.onNodeWithText("Lazer").performScrollTo().performClick()
        waitFor("Editar categoria")
        compose.onNodeWithText("Excluir", substring = true).performClick()
        waitFor("Excluir categoria?")
        click("Cancelar")
        waitFor("Lazer")
    }

    // Dois envios antes de o primeiro terminar não podem criar dois registros.
    @Test
    fun submittingTwiceSavesOnce() {
        waitFor("Ajustes")
        compose.activityRule.scenario.onActivity {
            val viewModel = ViewModelProvider(it)[MainViewModel::class.java]
            repeat(2) { viewModel.submit { save(Category(name = "Envio duplo")) } }
        }
        click("Ajustes")
        click("Categorias")
        waitFor("Envio duplo")
        compose.onNodeWithText("Envio duplo").assertExists()
    }
}
