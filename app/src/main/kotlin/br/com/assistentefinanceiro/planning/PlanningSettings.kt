package br.com.assistentefinanceiro.planning

import android.content.Context
import br.com.assistentefinanceiro.domain.planning.Horizon
import br.com.assistentefinanceiro.domain.planning.PlanningOptions

/** Como o saldo livre é calculado neste aparelho. */
class PlanningSettings(context: Context) {
    private val preferences = context.getSharedPreferences("planning", Context.MODE_PRIVATE)

    fun load() = PlanningOptions(
        horizon = Horizon.entries.firstOrNull { it.name == preferences.getString("horizon", null) }
            ?: Horizon.NEXT_PAYDAY,
        payday = preferences.getInt("payday", 0).takeIf { it in 1..31 },
        includeReceivables = preferences.getBoolean("receivables", false),
    )

    fun save(options: PlanningOptions) {
        preferences.edit()
            .putString("horizon", options.horizon.name)
            .putInt("payday", options.payday ?: 0)
            .putBoolean("receivables", options.includeReceivables)
            .apply()
    }
}
