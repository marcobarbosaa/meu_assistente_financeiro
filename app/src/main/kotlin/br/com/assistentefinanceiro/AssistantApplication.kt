package br.com.assistentefinanceiro

import android.app.Application
import br.com.assistentefinanceiro.data.FinanceRepository
import br.com.assistentefinanceiro.data.openDatabase
import br.com.assistentefinanceiro.domain.capture.BankPackages
import br.com.assistentefinanceiro.reminders.applyReminderSchedule

class AssistantApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Um encerramento forçado cancela o agendamento; abrir o app o refaz.
        applyReminderSchedule(this)
    }

    private val default by lazy { FinanceRepository(openDatabase(this)) }

    @Volatile
    private var replacement: FinanceRepository? = null

    /**
     * Um só banco por processo, para a tela e para o serviço de notificações. A primeira leitura
     * deve acontecer fora da thread principal. Os testes trocam por um banco próprio.
     */
    var repository: FinanceRepository
        get() = replacement ?: default
        set(value) {
            replacement = value
        }

    /** Pacotes cujas notificações são lidas. Os testes trocam, porque não são um banco. */
    @Volatile
    var capturePackages = BankPackages
}
