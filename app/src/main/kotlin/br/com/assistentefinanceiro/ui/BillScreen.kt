package br.com.assistentefinanceiro.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import br.com.assistentefinanceiro.MainViewModel
import br.com.assistentefinanceiro.domain.billing.BillStatus
import br.com.assistentefinanceiro.domain.billing.Slip
import br.com.assistentefinanceiro.domain.billing.SlipReading
import br.com.assistentefinanceiro.domain.billing.formatLine
import br.com.assistentefinanceiro.domain.billing.invoiceLike
import br.com.assistentefinanceiro.domain.billing.lineFor
import br.com.assistentefinanceiro.domain.billing.paidSimilarTo
import br.com.assistentefinanceiro.domain.billing.readSlip
import br.com.assistentefinanceiro.domain.billing.similarTo
import br.com.assistentefinanceiro.domain.billing.statusOf
import br.com.assistentefinanceiro.domain.billing.validateSlip
import br.com.assistentefinanceiro.domain.capture.BankPackages
import br.com.assistentefinanceiro.domain.model.BillSlip
import br.com.assistentefinanceiro.domain.model.Commitment
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.Occurrence
import br.com.assistentefinanceiro.domain.planning.capturedPayment
import java.time.LocalDate
import java.time.YearMonth

private const val NEW_ACCOUNT = "new"

@Composable
fun BillFormScreen(ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val today = LocalDate.now()
    var code by rememberSaveable { mutableStateOf("") }
    var payee by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var due by rememberSaveable { mutableStateOf("") }
    /** Conta prevista que o boleto preenche, como "id@mês", ou [NEW_ACCOUNT]; vazio, sem resposta. */
    var target by rememberSaveable { mutableStateOf("") }
    var readBarcode by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val reading = readSlip(code, today)
    val slip = (reading as? SlipReading.Read)?.slip
    val value = Money.parseBrl(amount) ?: Money(0)
    val date = due.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)

    /** Preenche o que o código diz; o que ele não diz fica para o usuário. */
    fun read(text: String) {
        code = text
        val found: Slip = (readSlip(text, today) as? SlipReading.Read)?.slip ?: return
        // Um espaço a mais no código não apaga o que já foi digitado.
        if (found.barcode == readBarcode) return
        readBarcode = found.barcode
        amount = found.amount?.editable().orEmpty()
        due = found.due?.toString().orEmpty()
        target = ""
    }

    val similar = if (slip != null && date != null && value > Money(0)) ledger.similarTo(value, date) else emptyList()
    val unanswered = similar.isNotEmpty() && target != NEW_ACCOUNT &&
        similar.none { "${it.commitment.id}@${it.month}" == target }
    val account = similar.firstOrNull { "${it.commitment.id}@${it.month}" == target }
    val commitment = account?.commitment ?: Commitment(description = payee.trim(), amount = value, firstDue = date ?: today)
    val draft = if (slip != null && date != null) {
        BillSlip(commitment.id, account?.month ?: YearMonth.from(date), slip.barcode, value, date)
    } else {
        null
    }
    val errors = draft?.let { ledger.validateSlip(it, commitment) }.orEmpty()

    Screen(title = "Novo boleto", onBack = navigator.back) {
        Muted("Cole ou digite a linha digitável. O número do código de barras também serve.")
        Field("Linha digitável", code, ::read, keyboard = KeyboardType.Number)
        if (slip == null) {
            if (code.isNotBlank() && reading is SlipReading.Rejected) Failure(reading.error.message)
            return@Screen
        }
        Muted("${slip.kind.label}. Os dígitos conferem, o que não garante que o boleto seja verdadeiro.")

        if (similar.isNotEmpty()) {
            SelectField(
                "É de uma conta já prevista?",
                listOf(NEW_ACCOUNT to "Não, é uma conta nova") + similar.map {
                    "${it.commitment.id}@${it.month}" to "${it.commitment.description}, ${it.due.format(ShortDay)}"
                },
                target,
            ) { target = it }
        }
        if (account == null) Field("Quem recebe", payee, { payee = it })
        Field("Valor (R$)", amount, { amount = it }, keyboard = KeyboardType.Decimal)
        slip.amount?.takeIf { it != value }?.let { Muted("O código diz ${it.format()}.") }
        PickerField("Vencimento", date?.format(FullDay) ?: "Escolher") { picking = true }
        if (slip.due == null) Muted("Este código não traz o vencimento. Copie do documento.")

        if (date != null && value > Money(0)) {
            ledger.invoiceLike(value, date, today)?.let { invoice ->
                Failure("Parece a fatura do cartão, que já entra sozinha no saldo livre.")
                SecondaryButton("Registrar o pagamento da fatura", { navigator.open("paycard/${invoice.cardId}") })
            }
            ledger.paidSimilarTo(value, date).firstOrNull()?.let {
                Muted("Atenção: ${it.commitment.description}, de ${it.amount.format()}, já foi dada como paga.")
            }
        }

        if (attempted) {
            if (unanswered) Failure("Diga se é de uma conta já prevista.")
            if (date == null) Failure("Informe o vencimento.")
            errors.forEach { Failure(it.message) }
        }
        PrimaryButton("Salvar boleto", enabled = !viewModel.busy, modifier = Modifier.padding(top = 20.dp), onClick = {
            attempted = true
            if (draft != null && !unanswered && errors.isEmpty()) viewModel.submit { addBill(commitment, draft) }
        })
    }

    if (picking) {
        DayPicker(date ?: today, onPick = { due = it.toString() }, onDismiss = { picking = false })
    }
}

/** Copiada só a pedido; o sistema não mostra o conteúdo na prévia da área de transferência. */
private fun Context.copyLine(line: String) {
    val clip = ClipData.newPlainText("Linha digitável", line)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/** O pagamento assistido: copiar, abrir o banco e conferir lá. O app não paga nada. */
@Composable
fun BoletoSection(occurrence: Occurrence, ledger: Ledger, viewModel: MainViewModel, navigator: Navigator) {
    val slip = occurrence.slip ?: return
    val context = LocalContext.current
    val line = lineFor(slip.barcode)
    val own = ledger.accounts.map { it.institutionId }
    val banks = BankPackages.entries.sortedByDescending { it.value.id in own }
    var bank by rememberSaveable { mutableStateOf(banks.first().key) }
    val status = ledger.statusOf(occurrence, LocalDate.now())

    Section("Boleto")
    Text(status.label, style = MaterialTheme.typography.titleSmall)
    Muted(formatLine(line))
    PrimaryButton(
        "Copiar linha digitável",
        {
            context.copyLine(line)
            viewModel.run { markSent(slip.commitmentId, slip.month, LocalDate.now()) }
            viewModel.message = "Linha copiada."
        },
        Modifier.padding(top = 12.dp),
    )
    SelectField("Pagar pelo", banks.map { it.key to it.value.label }, bank) { bank = it }
    SecondaryButton(
        "Abrir o app do banco",
        {
            val intent = context.packageManager.getLaunchIntentForPackage(bank)
            if (intent == null) {
                viewModel.message = "O app do ${BankPackages.getValue(bank).label} não está instalado."
            } else {
                context.startActivity(intent)
            }
        },
        Modifier.padding(top = 12.dp),
    )
    Muted("Confira o beneficiário e o valor no app do banco. O pagamento é autorizado só lá.")
    if (status == BillStatus.CHECKING) Muted("Copiar ou abrir o banco não marca como pago.")
    if (ledger.capturedPayment(occurrence) != null) {
        SecondaryButton("Há uma notificação parecida na revisão", { navigator.open("review/0") })
    }
}
