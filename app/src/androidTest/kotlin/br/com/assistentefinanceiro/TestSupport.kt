package br.com.assistentefinanceiro

import android.content.Context
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import br.com.assistentefinanceiro.data.FinanceRepository
import br.com.assistentefinanceiro.data.openDatabase
import org.junit.Assume.assumeTrue
import java.io.File

val targetContext: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

val app: AssistantApplication get() = targetContext.applicationContext as AssistantApplication

/** Os testes mexem em preferências e permissões: só no emulador. */
fun assumeEmulator() = assumeTrue(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")

/** Banco próprio do teste, vazio. O banco de verdade não é tocado. */
fun useTestDatabase(name: String) {
    targetContext.deleteDatabase(name)
    File(targetContext.noBackupFilesDir, "$name.key").delete()
    app.repository = FinanceRepository(openDatabase(targetContext, name))
}
