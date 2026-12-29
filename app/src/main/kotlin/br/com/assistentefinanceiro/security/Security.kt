package br.com.assistentefinanceiro.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class SecuritySettings(context: Context) {
    private val preferences = context.getSharedPreferences("security", Context.MODE_PRIVATE)

    private var lockState by mutableStateOf(preferences.getBoolean("lock", false))

    /** Estado do Compose: a tela precisa recompor quando o bloqueio é ligado. */
    var lockEnabled: Boolean
        get() = lockState
        set(value) {
            preferences.edit().putBoolean("lock", value).apply()
            lockState = value
        }

    var hideContent: Boolean
        get() = preferences.getBoolean("hide_content", true)
        set(value) = preferences.edit().putBoolean("hide_content", value).apply()
}

/** Impede capturas de tela e a miniatura na lista de apps recentes. */
fun Activity.applyContentProtection(hide: Boolean) {
    if (hide) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

fun Context.hasScreenLock(): Boolean = getSystemService(KeyguardManager::class.java).isDeviceSecure

/** Biometria ou a senha/PIN do próprio aparelho. O app não guarda credencial nenhuma. */
fun Activity.authenticate(onSuccess: () -> Unit) {
    val builder = BiometricPrompt.Builder(this).setTitle("Desbloquear o assistente")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
    } else {
        @Suppress("DEPRECATION")
        builder.setDeviceCredentialAllowed(true)
    }
    builder.build().authenticate(
        CancellationSignal(),
        mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onSuccess()
        },
    )
}
