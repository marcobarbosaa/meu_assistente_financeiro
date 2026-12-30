package br.com.assistentefinanceiro

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import br.com.assistentefinanceiro.security.SecuritySettings
import br.com.assistentefinanceiro.security.applyContentProtection
import br.com.assistentefinanceiro.security.authenticate
import br.com.assistentefinanceiro.security.hasScreenLock
import br.com.assistentefinanceiro.ui.AssistantApp
import br.com.assistentefinanceiro.ui.LockScreen
import br.com.assistentefinanceiro.ui.theme.AssistantTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val security by lazy { SecuritySettings(this) }

    // Registrados na Activity: o resultado chega mesmo com a tela bloqueada e fica no ViewModel.
    private val createBackup = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> if (uri != null) viewModel.writeExport(uri) else viewModel.pendingExport = null }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.readBackup(uri)
    }
    private val openStatement = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.readStatement(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyContentProtection(security.hideContent)
        setContent {
            AssistantTheme {
                // Fora do if: o que foi digitado continua guardado enquanto o app está bloqueado.
                val saved = rememberSaveableStateHolder()
                val lockOn = security.lockEnabled
                LaunchedEffect(lockOn) {
                    // Com o bloqueio ligado, a lista de apps recentes não mostra o conteúdo.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(!lockOn)
                }
                // Sem bloqueio de tela no aparelho não há com o que autenticar.
                val locked = security.lockEnabled && hasScreenLock() && !viewModel.unlocked
                if (locked) {
                    LaunchedEffect(Unit) { unlock() }
                    LockScreen(onUnlock = ::unlock)
                } else {
                    viewModel.exportName?.let { name ->
                        LaunchedEffect(name) {
                            viewModel.exportName = null
                            createBackup.launch(name)
                        }
                    }
                    saved.SaveableStateProvider("app") {
                        AssistantApp(
                            viewModel,
                            security,
                            onPickBackup = { openBackup.launch(arrayOf("*/*")) },
                            // Bancos não concordam no tipo MIME de OFX e CSV.
                            onPickStatement = { openStatement.launch(arrayOf("*/*")) },
                        )
                    }
                }
            }
        }
    }

    private fun unlock() = authenticate { viewModel.unlocked = true }

    override fun onStop() {
        super.onStop()
        // Sair do app sempre bloqueia, inclusive para o seletor de arquivos.
        if (!isChangingConfigurations) viewModel.unlocked = false
    }
}
