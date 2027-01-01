package br.com.assistentefinanceiro.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.ledger.asTransfer
import br.com.assistentefinanceiro.domain.ledger.counterpartFor
import br.com.assistentefinanceiro.domain.ledger.draftFor
import br.com.assistentefinanceiro.domain.ledger.transferDraft
import br.com.assistentefinanceiro.domain.ledger.transferPartner
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.ledger.paymentDraft
import br.com.assistentefinanceiro.domain.planning.pendingOccurrence
import br.com.assistentefinanceiro.domain.planning.receivableDraft
import br.com.assistentefinanceiro.domain.planning.settlementDraft
import br.com.assistentefinanceiro.security.SecuritySettings
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun Route(
    route: String,
    ledger: Ledger,
    viewModel: MainViewModel,
    security: SecuritySettings,
    navigator: Navigator,
    onPickBackup: () -> Unit,
    onPickStatement: () -> Unit,
) {
    val name = route.substringBefore('/')
    val argument = route.substringAfter('/', "0")
    val id = argument.substringBefore('@').toLong()
    // Só as rotas de vencimento levam o mês depois do @.
    val month = argument.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let(YearMonth::parse)
    when (name) {
        "home" -> HomeScreen(ledger, navigator)
        "transactions" -> TransactionsScreen(ledger, navigator)
        "planning" -> PlanningScreen(ledger, navigator)
        "commitment" -> CommitmentFormScreen(id, ledger, viewModel, navigator)
        "pay" -> SettleScreen(id, checkNotNull(month), ledger, viewModel, navigator)
        "newbill" -> BillFormScreen(ledger, viewModel, navigator)
        "calendar" -> CalendarScreen(ledger, navigator)
        "recurrences" -> RecurrencesScreen(ledger, viewModel, navigator)
        "alerts" -> AlertsScreen(navigator)
        "budgets" -> BudgetsScreen(ledger, navigator)
        "budget" -> BudgetFormScreen(id, ledger, viewModel, navigator)
        "goals" -> GoalsScreen(ledger, navigator)
        "goal" -> GoalScreen(id, ledger, viewModel, navigator)
        "editgoal" -> GoalFormScreen(id, ledger, viewModel, navigator)
        "receivables" -> ReceivablesScreen(ledger, navigator)
        "receivable" -> ReceivableScreen(id, ledger, viewModel, navigator)
        "editreceivable" -> ReceivableFormScreen(id, ledger, viewModel, navigator)
        "oweme" -> ReceivableFormScreen(0, ledger, viewModel, navigator, fromTransaction = id)
        "receive" -> {
            // Fixado na abertura: depois de gravar, não falta mais nada.
            val receivable = remember(route) { ledger.receivables.firstOrNull { it.id == id } }
            receivable?.let {
                val draft = remember(route) { ledger.receivableDraft(it, LocalDate.now()) }
                TransactionFormScreen(0, ledger, viewModel, navigator, suggestion = draft, receives = it)
            }
        }
        "paytx" -> {
            // Fixado na abertura: depois de gravar, o vencimento deixa de estar pendente.
            val occurrence = remember(route) {
                ledger.pendingOccurrence(id, checkNotNull(month))
            }
            if (occurrence == null) {
                Screen(title = "Vencimento", onBack = navigator.back) { Muted("Este vencimento já foi resolvido.") }
            } else {
                TransactionFormScreen(
                    0, ledger, viewModel, navigator,
                    suggestion = ledger.settlementDraft(occurrence, LocalDate.now()), settles = occurrence,
                )
            }
        }
        "invoices" -> ledger.cards.firstOrNull { it.id == id }?.let { InvoicesScreen(it, ledger, navigator) }
        "paycard" -> ledger.cards.firstOrNull { it.id == id }?.let { card ->
            val draft = remember(route) { ledger.paymentDraft(card, LocalDate.now()) }
            TransactionFormScreen(0, ledger, viewModel, navigator, suggestion = draft)
        }
        "analysis" -> Screen(title = "Análises") {
            Muted("Sem dados para analisar. As análises usam apenas os seus lançamentos.")
        }
        "settings" -> SettingsScreen(viewModel, security, navigator, onPickBackup)
        "import" -> ImportScreen(ledger, viewModel, navigator, onPickStatement)
        "tx" -> TransactionFormScreen(id, ledger, viewModel, navigator)
        "capture" -> CaptureScreen(ledger, viewModel, navigator)
        "review" -> ReviewScreen(ledger, viewModel, navigator)
        "confirm" -> ledger.captures.firstOrNull { it.id == id }?.let { record ->
            TransactionFormScreen(0, ledger, viewModel, navigator, listOf(id), ledger.draftFor(record))
        }
        "transfer" -> ledger.captures.firstOrNull { it.id == id }?.let { record ->
            // Fixado na abertura: uma notificação nova ou girar a tela não troca o par.
            val partnerId = rememberSaveable(id) { ledger.transferPartner(record)?.id ?: 0L }
            ledger.captures.firstOrNull { it.id == partnerId }?.let { partner ->
                TransactionFormScreen(
                    0, ledger, viewModel, navigator,
                    listOf(record.id, partner.id), ledger.transferDraft(record, partner),
                )
            }
        }
        "merge" -> ledger.captures.firstOrNull { it.id == id }?.let { record ->
            val registeredId = rememberSaveable(id) { ledger.counterpartFor(record)?.id ?: 0L }
            val registered = ledger.transactions.firstOrNull { it.id == registeredId }
            registered?.let { ledger.asTransfer(it, record) }?.let { transfer ->
                TransactionFormScreen(transfer.id, ledger, viewModel, navigator, listOf(id), transfer)
            }
        }
        "accounts" -> AccountsScreen(ledger, navigator)
        "account" -> AccountFormScreen(id, ledger, viewModel, navigator)
        "cards" -> CardsScreen(ledger, navigator)
        "card" -> CardFormScreen(id, ledger, viewModel, navigator)
        "categories" -> CategoriesScreen(ledger, viewModel, navigator)
    }
}
