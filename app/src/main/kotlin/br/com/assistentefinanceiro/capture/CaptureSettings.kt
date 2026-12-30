package br.com.assistentefinanceiro.capture

import android.content.Context
import br.com.assistentefinanceiro.domain.capture.DiscardReason
import br.com.assistentefinanceiro.domain.model.Institution

/** Preferências e contagens da captura. Não guarda conteúdo de notificação. */
class CaptureSettings(context: Context) {
    private val preferences = context.getSharedPreferences("capture", Context.MODE_PRIVATE)

    fun isEnabled(institution: Institution): Boolean = preferences.getBoolean("enabled_${institution.id}", true)

    fun setEnabled(institution: Institution, enabled: Boolean) =
        preferences.edit().putBoolean("enabled_${institution.id}", enabled).apply()

    var lastCaptureAt: Long
        get() = preferences.getLong("last_capture", 0)
        set(value) = preferences.edit().putLong("last_capture", value).apply()

    var failures: Int
        get() = preferences.getInt("failures", 0)
        set(value) = preferences.edit().putInt("failures", value).apply()

    fun discarded(reason: DiscardReason): Int = preferences.getInt("discarded_${reason.name}", 0)

    fun countDiscard(reason: DiscardReason) =
        preferences.edit().putInt("discarded_${reason.name}", discarded(reason) + 1).apply()
}
