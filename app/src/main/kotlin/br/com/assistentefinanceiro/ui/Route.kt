package br.com.assistentefinanceiro.ui

import androidx.compose.runtime.Composable
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.security.SecuritySettings

@Composable
fun Route(
    route: String,
    ledger: Ledger,
    viewModel: MainViewModel,
    security: SecuritySettings,
    navigator: Navigator,
    onPickBackup: () -> Unit,
) {
    val name = route.substringBefore('/')
    val id = route.substringAfter('/', "0").toLong()
    when (name) {
        "home" -> HomeScreen(ledger, navigator)
        "transactions" -> TransactionsScreen(ledger, navigator)
        "planning" -> Screen(title = "Planejamento") { Muted("Nenhum orçamento ou meta.") }
        "analysis" -> Screen(title = "Análises") {
            Muted("Sem dados para analisar. As análises usam apenas os seus lançamentos.")
        }
        "settings" -> SettingsScreen(viewModel, security, navigator, onPickBackup)
        "tx" -> TransactionFormScreen(id, ledger, viewModel, navigator)
        "accounts" -> AccountsScreen(ledger, navigator)
        "account" -> AccountFormScreen(id, ledger, viewModel, navigator)
        "cards" -> CardsScreen(ledger, navigator)
        "card" -> CardFormScreen(id, ledger, viewModel, navigator)
        "categories" -> CategoriesScreen(ledger, viewModel, navigator)
    }
}
