package br.com.assistentefinanceiro

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import br.com.assistentefinanceiro.data.FinanceRepository
import br.com.assistentefinanceiro.data.openDatabase
import org.junit.Assume.assumeTrue
import java.io.File

val targetContext: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

val app: AssistantApplication get() = targetContext.applicationContext as AssistantApplication

/** Os testes mexem em preferências e permissões: só no emulador. */
fun assumeEmulator() = assumeTrue(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")

const val LISTENER =
    "br.com.assistentefinanceiro/br.com.assistentefinanceiro.capture.BankNotificationListener"

// O `sh` é necessário para as aspas: executeShellCommand separa o comando em cada espaço.
fun shell(command: String): String {
    val (output, input) = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommandRw("sh")
    ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write("$command\n".toByteArray()) }
    return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
}

/** Banco próprio do teste, vazio. O banco de verdade não é tocado. */
fun useTestDatabase(name: String) {
    targetContext.deleteDatabase(name)
    File(targetContext.noBackupFilesDir, "$name.key").delete()
    app.repository = FinanceRepository(openDatabase(targetContext, name))
}
