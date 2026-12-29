package br.com.assistentefinanceiro

import android.os.Build
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.assistentefinanceiro.security.SecuritySettings
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecurityTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    @After
    fun clear() {
        // Apaga as preferências do app: só no emulador.
        assumeTrue(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
        context.deleteSharedPreferences("security")
    }

    // Sem isto, ligar o bloqueio não recompõe a tela e ela nunca passa a observar o desbloqueio.
    @Test
    fun turningTheLockOnIsSeenByTheScreen() {
        val security = SecuritySettings(context)
        compose.setContent { BasicText(if (security.lockEnabled) "ligado" else "desligado") }

        compose.runOnIdle { security.lockEnabled = true }

        compose.onNodeWithText("ligado").assertExists()
    }
}
