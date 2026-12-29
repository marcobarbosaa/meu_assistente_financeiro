package br.com.assistentefinanceiro

import android.app.Application
import br.com.assistentefinanceiro.data.FinanceRepository
import br.com.assistentefinanceiro.data.openDatabase

class AssistantApplication : Application() {
    /** Um só banco por processo. A primeira leitura deve acontecer fora da thread principal. */
    val repository by lazy { FinanceRepository(openDatabase(this)) }
}
