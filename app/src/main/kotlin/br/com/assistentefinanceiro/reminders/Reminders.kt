package br.com.assistentefinanceiro.reminders

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import br.com.assistentefinanceiro.AssistantApplication
import br.com.assistentefinanceiro.MainActivity
import br.com.assistentefinanceiro.R
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.planning.reminders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.TimeUnit

private const val CHANNEL = "due"
private const val JOB_ID = 1
private const val PERIOD_HOURS = 6L

class ReminderSettings(context: Context) {
    private val preferences = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = preferences.getBoolean("enabled", false)
        set(value) = preferences.edit().putBoolean("enabled", value).apply()

    var daysBefore: Int
        get() = preferences.getInt("days_before", 3)
        set(value) = preferences.edit().putInt("days_before", value).apply()

    /** O que já foi avisado, para não repetir. Só identificadores e datas. */
    var sent: Set<String>
        get() = preferences.getStringSet("sent", emptySet()).orEmpty()
        set(value) = preferences.edit().putStringSet("sent", value).apply()
}

/** Agenda ou cancela a verificação periódica, conforme a preferência. */
fun applyReminderSchedule(context: Context) {
    val scheduler = context.getSystemService(JobScheduler::class.java)
    if (!ReminderSettings(context).enabled) {
        scheduler.cancel(JOB_ID)
        context.getSystemService(NotificationManager::class.java).cancelAll()
        ReminderSettings(context).sent = emptySet()
        return
    }
    if (scheduler.getPendingJob(JOB_ID) != null) return
    scheduler.schedule(
        JobInfo.Builder(JOB_ID, ComponentName(context, ReminderJob::class.java))
            .setPeriodic(TimeUnit.HOURS.toMillis(PERIOD_HOURS))
            .setPersisted(true)
            .build(),
    )
}

/** Avisa o que ainda não foi avisado; a mesma conta volta a avisar quando passa a vencida. */
fun notifyReminders(context: Context, ledger: Ledger, today: LocalDate) {
    val settings = ReminderSettings(context)
    val manager = context.getSystemService(NotificationManager::class.java)
    if (!settings.enabled || !manager.areNotificationsEnabled()) return

    manager.createNotificationChannel(
        NotificationChannel(CHANNEL, "Vencimentos", NotificationManager.IMPORTANCE_DEFAULT),
    )
    val open = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )
    fun builder(title: String) = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_planning)
        .setContentTitle(title)
        .setContentIntent(open)
        .setAutoCancel(true)

    val current = ledger.reminders(today, settings.daysBefore)
    val marks = current.map { "${it.key}|${it.text}" }
    // O que foi pago, cancelado ou excluído sai da barra.
    val keys = current.map { it.key }.toSet()
    settings.sent.map { it.substringBefore('|') }.filter { it !in keys }.forEach { manager.cancel(it, 0) }
    current.zip(marks).filter { it.second !in settings.sent }.forEach { (reminder, _) ->
        manager.notify(
            reminder.key,
            0,
            builder(reminder.title)
                .setContentText(reminder.text)
                // Nada na tela bloqueada, nem o nome da conta, qualquer que seja o ajuste do aparelho.
                .setVisibility(Notification.VISIBILITY_SECRET)
                .build(),
        )
    }
    settings.sent = marks.toSet()
}

class ReminderJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            try {
                val ledger = (application as AssistantApplication).repository.ledger.first()
                notifyReminders(this@ReminderJob, ledger, LocalDate.now())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Sem registro em log: a próxima execução tenta de novo.
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
