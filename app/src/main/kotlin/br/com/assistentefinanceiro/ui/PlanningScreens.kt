package br.com.assistentefinanceiro.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.billing.statusOf
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.CommitmentKind
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.Horizon
import br.com.assistentefinanceiro.domain.planning.Occurrence
import br.com.assistentefinanceiro.domain.planning.capturedPayment
import br.com.assistentefinanceiro.domain.planning.paymentCandidates
import br.com.assistentefinanceiro.domain.planning.pendingOccurrence
import br.com.assistentefinanceiro.domain.planning.pendingOccurrences
import br.com.assistentefinanceiro.domain.planning.validate
import br.com.assistentefinanceiro.planning.PlanningSettings
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

internal val FullDay = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val MonthName = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PtBr)
private const val DAYS_AHEAD = 60L
private const val SETTLED_SHOWN = 6

private fun Occurrence.describe(today: LocalDate, evidence: String? = null) = listOfNotNull(
    "Vence ${due.format(ShortDay)}",
    "atrasada".takeIf { due < today },
    "a receber".takeIf { commitment.kind == CommitmentKind.RECEIVABLE },
    "valor estimado".takeIf { estimated },
    evidence,
).joinToString(", ")

/** Notificação ainda na revisão não é lançamento: o texto não diz que já está registrada. */
private fun Ledger.evidenceFor(occurrence: Occurrence): String? = when {
    occurrence.commitment.kind != CommitmentKind.PAYABLE -> null
    paymentCandidates(occurrence).isNotEmpty() -> "parece já registrada"
    capturedPayment(occurrence) != null -> "há notificação parecida na revisão"
    else -> null
}

@Composable
fun PlanningScreen(ledger: Ledger, navigator: Navigator) {
    val context = LocalContext.current
    val settings = remember { PlanningSettings(context) }
    var options by remember { mutableStateOf(settings.load()) }
    var payday by rememberSaveable { mutableStateOf(settings.load().payday?.toString() ?: "") }
    val today = LocalDate.now()

    Screen(
        title = "Planejamento",
        action = { PrimaryButton("Adicionar conta a pagar", { navigator.open("commitment/0") }) },
    ) {
        SecondaryButton("Adicionar boleto", { navigator.open("newbill/0") }, Modifier.padding(top = 12.dp))
        ListRow("Calendário", "Vencimentos, faturas e recebimentos por data", onClick = { navigator.open("calendar/0") })
        ListRow("Recorrências", "Assinaturas e cobranças que se repetem", onClick = { navigator.open("recurrences/0") })
        ListRow("Alertas", "Aviso antes de vencer", onClick = { navigator.open("alerts/0") })
        ListRow("Orçamentos", "Teto do mês, geral ou por categoria", onClick = { navigator.open("budgets/0") })
        ListRow("Metas", "Quanto já guardou e quando completa", onClick = { navigator.open("goals/0") })
        ListRow("Valores a receber", "Empréstimos, reembolsos e divisões", onClick = { navigator.open("receivables/0") })

        Section("Próximos vencimentos")
        val upcoming = ledger.pendingOccurrences(today.plusDays(DAYS_AHEAD))
        if (upcoming.isEmpty()) Muted("Nada previsto para os próximos $DAYS_AHEAD dias.")
        upcoming.forEach {
            ListRow(
                title = it.commitment.description,
                subtitle = if (it.slip == null) {
                    it.describe(today, ledger.evidenceFor(it))
                } else {
                    "Boleto, vence ${it.due.format(ShortDay)}. ${ledger.statusOf(it, today).label}"
                },
                value = it.amount.format(),
                onClick = { navigator.open("pay/${it.commitment.id}@${it.month}") },
            )
        }

        if (ledger.commitments.isNotEmpty()) {
            Section("Cadastradas")
            ledger.commitments.sortedBy { it.description.lowercase(PtBr) }.forEach {
                ListRow(
                    title = it.description,
                    subtitle = if (it.monthly) "Todo mês, dia ${it.firstDue.dayOfMonth}" else "Uma vez, ${it.firstDue.format(FullDay)}",
                    value = it.amount.format(),
                    onClick = { navigator.open("commitment/${it.id}") },
                )
            }
        }

        Section("Cálculo do saldo livre")
        SelectField("Período", Horizon.entries.map { it to it.label }, options.horizon) {
            options = options.copy(horizon = it)
            settings.save(options)
        }
        if (options.horizon == Horizon.NEXT_PAYDAY) {
            val day = payday.toIntOrNull()?.takeIf { it in 1..31 }
            Field(
                "Dia do salário",
                payday,
                {
                    payday = it
                    options = options.copy(payday = it.toIntOrNull()?.takeIf { d -> d in 1..31 })
                    settings.save(options)
                },
                keyboard = KeyboardType.Number,
                error = "Dia de 1 a 31.".takeIf { payday.isNotBlank() && day == null },
            )
        }
        SwitchRow(
            title = "Contar recebimentos previstos",
            subtitle = "Soma ao saldo livre o que ainda não entrou.",
            checked = options.includeReceivables,
        ) {
            options = options.copy(includeReceivables = it)
            settings.save(options)
        }
    }
}

@Composable
fun CommitmentFormScreen(id: Long, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val original = remember(id) { ledger.commitments.firstOrNull { it.id == id } }
    var kind by rememberSaveable { mutableStateOf(original?.kind ?: CommitmentKind.PAYABLE) }
    var description by rememberSaveable { mutableStateOf(original?.description ?: "") }
    var amount by rememberSaveable { mutableStateOf(original?.amount?.editable() ?: "") }
    var firstDue by rememberSaveable { mutableStateOf((original?.firstDue ?: LocalDate.now()).toString()) }
    var monthly by rememberSaveable { mutableStateOf(original?.monthly ?: false) }
    var ends by rememberSaveable { mutableStateOf(original?.lastDue != null) }
    var lastDue by rememberSaveable { mutableStateOf((original?.lastDue ?: original?.firstDue ?: LocalDate.now()).toString()) }
    var estimated by rememberSaveable { mutableStateOf(original?.estimated ?: false) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }

    val draft = Commitment(
        id = id,
        kind = kind,
        description = description.trim(),
        amount = Money.parseBrl(amount) ?: Money(0),
        firstDue = LocalDate.parse(firstDue),
        monthly = monthly,
        lastDue = LocalDate.parse(lastDue).takeIf { monthly && ends },
        estimated = estimated,
    )
    val errors = draft.validate()

    Screen(title = if (id == 0L) "Nova conta a pagar" else "Conta prevista", onBack = navigator.back) {
        SelectField("Tipo", CommitmentKind.entries.map { it to it.label }, kind) { kind = it }
        Field("Nome", description, { description = it })
        Field("Valor (R$)", amount, { amount = it }, keyboard = KeyboardType.Decimal)
        PickerField("Primeiro vencimento", draft.firstDue.format(FullDay)) { picking = "first" }
        SwitchRow("Repete todo mês", "Aluguel, internet, assinatura.", monthly) { monthly = it }
        if (monthly) {
            SwitchRow("Tem último mês", "Carnê ou financiamento.", ends) { ends = it }
            if (ends) PickerField("Último mês, qualquer dia dele", LocalDate.parse(lastDue).format(FullDay)) { picking = "last" }
        }
        SwitchRow("O valor varia", "Totais com ele aparecem como estimados.", estimated) { estimated = it }
        Muted("A fatura do cartão não precisa ser cadastrada: ela já entra sozinha.")
        if (attempted) errors.forEach { Failure(it.message) }
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
            PrimaryButton("Salvar", enabled = !viewModel.busy, onClick = {
                attempted = true
                if (errors.isEmpty()) viewModel.submit { save(draft) }
            })
            if (id != 0L) SecondaryButton("Excluir", { confirmingDelete = true })
        }

        val cancelled = ledger.slips.filter { it.commitmentId == id && it.cancelled }
        if (cancelled.isNotEmpty()) {
            Section("Boletos cancelados")
            cancelled.forEach {
                ListRow(
                    title = "Vencimento ${it.due.format(FullDay)}",
                    subtitle = it.amount.format(),
                    value = "Reativar",
                    onClick = { viewModel.run { setCancelled(id, it.month, false) } },
                )
            }
        }

        val settled = ledger.settlements.filter { it.commitmentId == id }.sortedByDescending { it.month }
        if (settled.isNotEmpty()) {
            Section("Resolvidas")
            settled.take(SETTLED_SHOWN).forEach {
                ListRow(
                    title = it.month.format(MonthName).replaceFirstChar { c -> c.titlecase(PtBr) },
                    subtitle = if (it.transactionId == null) "Sem lançamento" else "Com lançamento",
                    value = "Reabrir",
                    onClick = { viewModel.run { unsettle(id, it.month) } },
                )
            }
        }
    }

    picking?.let { which ->
        DayPicker(
            LocalDate.parse(if (which == "first") firstDue else lastDue),
            onPick = { if (which == "first") firstDue = it.toString() else lastDue = it.toString() },
            onDismiss = { picking = null },
        )
    }
    if (confirmingDelete) {
        ConfirmDialog(
            title = "Excluir conta prevista?",
            text = "Os lançamentos já registrados continuam.",
            confirm = "Excluir",
            onConfirm = {
                confirmingDelete = false
                viewModel.submit { deleteCommitment(id) }
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

/** Resolver um vencimento: registrar o pagamento, apontar um lançamento ou dar como pago. */
@Composable
fun SettleScreen(id: Long, month: YearMonth, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val today = LocalDate.now()
    val occurrence = ledger.pendingOccurrence(id, month)
    var confirming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var cancelling by rememberSaveable { mutableStateOf(false) }

    Screen(title = occurrence?.commitment?.description ?: "Vencimento", onBack = navigator.back) {
        if (occurrence == null) {
            Muted("Este vencimento já foi resolvido.")
            return@Screen
        }
        val receivable = occurrence.commitment.kind == CommitmentKind.RECEIVABLE
        Muted(occurrence.describe(today))
        AmountLine(if (occurrence.slip == null) "Valor previsto" else "Valor", occurrence.amount, emphasis = true)
        BoletoSection(occurrence, ledger, viewModel, navigator)
        PrimaryButton(
            if (receivable) "Registrar recebimento" else "Registrar pagamento",
            { navigator.open("paytx/$id@$month") },
            Modifier.padding(top = 16.dp),
        )
        val candidates = ledger.paymentCandidates(occurrence)
        if (candidates.isNotEmpty()) {
            Section("Já está registrado?")
            candidates.forEach {
                ListRow(
                    title = "É este: ${it.description.ifBlank { it.type.label }}",
                    subtitle = it.date.format(FullDay),
                    value = it.amount.format(),
                    onClick = { viewModel.submit { settle(id, month, it.id) } },
                )
            }
        }
        SecondaryButton(
            if (receivable) "Já recebi, sem lançamento" else "Já foi pago, sem lançamento",
            { confirming = true },
            Modifier.padding(top = 16.dp),
        )
        if (occurrence.slip != null) {
            SecondaryButton("Cancelar boleto", { cancelling = true }, Modifier.padding(top = 8.dp))
            SecondaryButton("Excluir boleto", { removing = true }, Modifier.padding(top = 8.dp))
        }
    }

    if (cancelling) {
        ConfirmDialog(
            title = "Cancelar boleto?",
            text = if (occurrence?.commitment?.monthly == true) {
                "A cobrança deste mês deixa de contar. Se o boleto só foi reemitido, exclua este e cadastre o novo."
            } else {
                "A cobrança deixa de contar. Dá para reativar na conta."
            },
            confirm = "Cancelar boleto",
            onConfirm = {
                cancelling = false
                viewModel.submit { setCancelled(id, month, true) }
            },
            onDismiss = { cancelling = false },
        )
    }

    if (removing) {
        val monthly = occurrence?.commitment?.monthly == true
        ConfirmDialog(
            title = "Excluir boleto?",
            text = if (monthly) {
                "A conta continua prevista, sem o boleto deste mês."
            } else {
                "A conta deste boleto sai junto. Lançamentos já registrados continuam."
            },
            confirm = "Excluir",
            onConfirm = {
                removing = false
                viewModel.submit { if (monthly) removeSlip(id, month) else deleteCommitment(id) }
            },
            onDismiss = { removing = false },
        )
    }

    if (confirming) {
        ConfirmDialog(
            title = "Dar como resolvido?",
            text = "Nada é lançado nem sai do saldo. Use quando o saldo da conta já reflete este valor.",
            confirm = "Confirmar",
            onConfirm = {
                confirming = false
                viewModel.submit { settle(id, month, null) }
            },
            onDismiss = { confirming = false },
        )
    }
}
