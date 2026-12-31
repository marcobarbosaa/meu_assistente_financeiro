package br.com.assistentefinanceiro.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.reminders.ReminderSettings
import br.com.assistentefinanceiro.reminders.applyReminderSchedule

private val DaysBefore = listOf(
    0 to "No dia",
    1 to "1 dia antes",
    3 to "3 dias antes",
    7 to "7 dias antes",
)

@Composable
fun AlertsScreen(navigator: Navigator) {
    val context = LocalContext.current
    val settings = remember { ReminderSettings(context) }
    var enabled by remember { mutableStateOf(settings.enabled) }
    var days by remember { mutableIntStateOf(settings.daysBefore) }
    var allowed by remember {
        mutableStateOf(context.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }

    Screen(title = "Alertas", onBack = navigator.back) {
        SwitchRow(
            title = "Avisar vencimentos",
            subtitle = "Contas, boletos, fechamento e vencimento de faturas. Sem valores no aviso.",
            checked = enabled,
        ) {
            enabled = it
            settings.enabled = it
            applyReminderSchedule(context)
            if (it && !allowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (enabled) {
            SelectField("Quando avisar", DaysBefore, days) {
                days = it
                settings.daysBefore = it
            }
            Muted("O Android decide o horário exato; a verificação acontece algumas vezes por dia.")
            if (!allowed) {
                Failure("As notificações do app estão desativadas no Android.")
                SecondaryButton(
                    "Abrir ajustes de notificação",
                    {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                        )
                    },
                    Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}
