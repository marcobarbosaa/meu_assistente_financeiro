package br.com.assistentefinanceiro.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.security.SecuritySettings
import br.com.assistentefinanceiro.security.applyContentProtection
import br.com.assistentefinanceiro.security.authenticate
import br.com.assistentefinanceiro.security.hasScreenLock

private const val MIN_PASSWORD = 8

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    security: SecuritySettings,
    navigator: Navigator,
    onPickBackup: () -> Unit,
) {
    val activity = LocalActivity.current
    val context = LocalContext.current
    var hide by remember { mutableStateOf(security.hideContent) }
    var exporting by rememberSaveable { mutableStateOf(false) }
    Screen(title = "Ajustes") {
        Section("Cadastros")
        ListRow("Contas", onClick = { navigator.open("accounts") })
        ListRow("Cartões", onClick = { navigator.open("cards") })
        ListRow("Categorias", onClick = { navigator.open("categories") })

        Section("Importação")
        ListRow("Importar extrato ou fatura", "OFX ou CSV", onClick = { navigator.open("import") })

        Section("Captura")
        ListRow("Captura de notificações", onClick = { navigator.open("capture") })

        Section("Backup")
        ListRow(
            "Exportar backup",
            "Arquivo cifrado com uma senha sua. Sem a senha ele não abre.",
            onClick = { exporting = true },
        )
        ListRow(
            "Restaurar backup",
            "Substitui todos os dados atuais pelos do arquivo.",
            onClick = onPickBackup,
        )

        Section("Segurança")
        val canLock = context.hasScreenLock()
        SwitchRow(
            title = "Bloquear o app",
            subtitle = if (canLock) {
                "Pede biometria ou a senha do aparelho ao abrir."
            } else {
                "Defina um PIN ou senha no aparelho para usar."
            },
            checked = security.lockEnabled && canLock,
            enabled = canLock,
        ) { wanted ->
            // Ligar ou desligar exige autenticar, senão quem pegasse o app aberto desligaria.
            activity?.authenticate {
                security.lockEnabled = wanted
                viewModel.unlocked = true
            }
        }
        SwitchRow(
            title = "Ocultar conteúdo",
            subtitle = "Bloqueia capturas de tela e a miniatura nos apps recentes.",
            checked = hide,
        ) { wanted ->
            security.hideContent = wanted
            hide = wanted
            activity?.applyContentProtection(wanted)
        }
        Muted("Versão ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}")
    }

    if (exporting) {
        ExportDialog(
            onDismiss = { exporting = false },
            onConfirm = { password ->
                exporting = false
                viewModel.prepareExport(password.toCharArray())
            },
        )
    }
    viewModel.restoreContent?.let { content ->
        RestoreDialog(
            onDismiss = { viewModel.restoreContent = null },
            onConfirm = { password ->
                viewModel.restoreContent = null
                viewModel.run(onDone = { viewModel.message = "Backup restaurado." }) {
                    restore(content, password.toCharArray())
                }
            },
        )
    }
}
@Composable
fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ExportDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val ok = password.length >= MIN_PASSWORD && password == repeated

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Senha do backup") },
        text = {
            Column {
                Text("Guarde a senha: não há como recuperá-la.")
                Field("Senha (mínimo $MIN_PASSWORD)", password, { password = it }, password = true)
                Field(
                    "Repita a senha",
                    repeated,
                    { repeated = it },
                    password = true,
                    error = "As senhas são diferentes.".takeIf { repeated.isNotEmpty() && repeated != password },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(password) }, enabled = ok) { Text("Exportar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun RestoreDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restaurar backup?") },
        text = {
            Column {
                Text("Todos os dados atuais serão substituídos pelos do arquivo.")
                Field("Senha do backup", password, { password = it }, password = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password) }, enabled = password.isNotEmpty()) { Text("Substituir") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Assistente bloqueado", style = MaterialTheme.typography.titleLarge)
            PrimaryButton("Desbloquear", onUnlock, Modifier.padding(top = 16.dp))
        }
    }
}
