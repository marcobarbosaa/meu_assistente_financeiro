package br.com.assistentefinanceiro.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Subscription
import br.com.assistentefinanceiro.domain.model.SubscriptionStatus
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.Recurrence
import br.com.assistentefinanceiro.domain.planning.asCommitment
import br.com.assistentefinanceiro.domain.planning.recurrences
import br.com.assistentefinanceiro.domain.planning.similarAccount
import java.time.LocalDate

private const val HISTORY_SHOWN = 6

private fun Recurrence.describe() = listOfNotNull(
    if (onCard) "No cartão" else "Na conta",
    next?.let { "próxima cobrança ${it.format(ShortDay)}" },
    "cancelada".takeIf { status == SubscriptionStatus.CANCELLED },
    increase?.takeIf { it > Money(0) }?.let { "subiu ${it.format()}" },
).joinToString(", ")

@Composable
fun RecurrencesScreen(ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    var expanded by rememberSaveable { mutableStateOf("") }
    val (suggested, answered) = ledger.recurrences(LocalDate.now()).partition { it.status == null }
    val ignored = ledger.subscriptions.filter { it.status == SubscriptionStatus.IGNORED }

    fun answer(item: Recurrence, status: SubscriptionStatus) =
        viewModel.run { save(Subscription(item.key, item.name, status)) }

    @Composable
    fun Item(item: Recurrence) {
        ListRow(
            title = item.name,
            subtitle = item.describe(),
            value = item.monthly.format(),
            onClick = { expanded = if (expanded == item.key) "" else item.key },
        )
        if (expanded != item.key) return
        AmountLine("Estimativa por ano", item.yearly)
        Muted("Cobranças registradas")
        item.charges.takeLast(HISTORY_SHOWN).reversed().forEach { AmountLine(it.date.format(FullDay), it.amount) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
            when (item.status) {
                null -> {
                    PrimaryButton("É recorrente", { answer(item, SubscriptionStatus.ACTIVE) })
                    SecondaryButton("Não é", { answer(item, SubscriptionStatus.IGNORED) })
                }
                SubscriptionStatus.ACTIVE -> SecondaryButton("Cancelei", { answer(item, SubscriptionStatus.CANCELLED) })
                else -> SecondaryButton("Voltou a cobrar", { answer(item, SubscriptionStatus.ACTIVE) })
            }
        }
        if (item.status == SubscriptionStatus.ACTIVE) {
            val commitment = ledger.asCommitment(item)
            if (commitment != null) {
                val similar = ledger.similarAccount(item, LocalDate.now())
                if (similar != null) Muted("Já há uma conta parecida nas previstas: ${similar.description}.")
                SecondaryButton(
                    if (similar == null) "Incluir nas contas previstas" else "Incluir mesmo assim",
                    { viewModel.run { save(commitment) } },
                    Modifier.padding(top = 8.dp),
                )
            } else if (item.onCard) {
                Muted("No cartão, o valor já entra na fatura.")
            }
        }
    }

    Screen(title = "Recorrências", onBack = navigator.back) {
        if (suggested.isEmpty() && answered.isEmpty()) {
            Muted("Três cobranças mensais com o mesmo nome aparecem aqui para você confirmar.")
        }
        if (suggested.isNotEmpty()) {
            Section("Parecem se repetir")
            suggested.forEach { Item(it) }
        }
        val active = answered.filter { it.status == SubscriptionStatus.ACTIVE }
        if (active.isNotEmpty()) {
            Section("Confirmadas")
            AmountLine("Por mês", active.fold(Money(0)) { sum, item -> sum + item.monthly }, emphasis = true)
            active.forEach { Item(it) }
        }
        val cancelled = answered.filter { it.status == SubscriptionStatus.CANCELLED }
        if (cancelled.isNotEmpty()) {
            Section("Canceladas")
            cancelled.forEach { Item(it) }
        }
        if (ignored.isNotEmpty()) {
            Section("Descartadas")
            ignored.forEach {
                ListRow(title = it.name, value = "Rever", onClick = { viewModel.run { forgetSubscription(it.key) } })
            }
        }
    }
}
