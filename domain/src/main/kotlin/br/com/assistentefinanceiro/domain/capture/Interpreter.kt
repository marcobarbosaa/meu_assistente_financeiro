package br.com.assistentefinanceiro.domain.capture

import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId

/** Só estes pacotes têm o conteúdo lido. Identificadores conferidos na Play Store. */
val BankPackages: Map<String, Institution> = mapOf(
    "br.com.intermedium" to Institution.INTER,
    "com.nu.production" to Institution.NUBANK,
    "com.picpay" to Institution.PICPAY,
)

enum class DiscardReason(val label: String) {
    SENSITIVE("Senha, código ou segurança"),
    PROMOTION("Propaganda"),
    NOT_COMPLETED("Recusada, agendada ou lembrete"),
    NO_AMOUNT("Sem valor"),
}

data class RawNotification(
    val institution: Institution,
    val title: String,
    val text: String,
    val bigText: String,
    val receivedAt: Long,
    val postedWhen: Long,
    val key: String = "",
)

sealed interface CaptureOutcome {
    data class Captured(val record: CaptureRecord) : CaptureOutcome

    data class Discarded(val reason: DiscardReason) : CaptureOutcome
}

// Comparadas com o texto em minúsculas e sem acentos.
private val Sensitive = Regex(
    """\b(codigos?|senhas?|tokens?|autenticacao|verificacao|dispositivos?|logins?|i-?safe|chave de seguranca)\b|""" +
        """nao compartilhe|\btentativa de|\bsuspeit|voce (reconhece|fez) (est|ess)""",
)
private val Promotion = Regex(
    """aproveite|\boferta|promocao|convide|indique|\bganhe\b|concorra|sorteio|emprestimo|pre-?aprovad|""" +
        """\binvista\b|\bcupom\b|parcele (suas|em ate)|limite (foi )?aumentad|aumento de limite""",
)

// Sinal de que o dinheiro se moveu: uma palavra de propaganda ou "agendado" ao lado não basta.
private val Completed = Regex(
    """\b(enviad[oa]|recebid[oa]|debitad[oa]|realizad[oa]|efetuad[oa])\b|compra[^\n]{0,40}\baprovad""",
)
private val NotDone = Regex(
    """recusad|negad|bloquead|nao foi possivel|""" +
        """nao (foi )?(concluid|enviad|efetuad|realizad|aprovad|autorizad)|""" +
        """sera (enviad|debitad|realizad|efetuad)|nao (se )?esqueca|lembrete|""" +
        """recebeu (uma |um )?(cobranca|pedido|solicitacao|boleto)|""" +
        """fatura[^\n]{0,30}\b(vence|fechou|fechada|disponivel)|\bvence (hoje|amanha|em|dia)\b""",
)
private val Cancelled = Regex("""cancelad""")
private val Scheduled = Regex("""agendad""")
private val Amount = Regex("""R\$[\s\u00a0]*(\d[\d.]*(?:,\d{2})?)""")

private val Refund = Regex("""estorn|reembols""")
private val CardBill = Regex("""(pagamento|pagou)\b[^\n]{0,20}\bfatura|fatura paga""")
private val Incoming = Regex("""(pix|transferencia) recebid|voce recebeu|\bte (pagou|enviou|transferiu|fez um pix)""")
private val Outgoing = Regex(
    """compra|(pix|transferencia) enviad|voce (enviou|pagou|transferiu)|pagamento (efetuado|realizado|aprovado)""",
)

internal fun normalize(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "").lowercase()
/**
 * Interpretador genérico, ainda sem amostras reais: sugere valor, tipo e cartão para o usuário
 * confirmar. Nada daqui vira lançamento sozinho.
 */
fun interpret(
    notification: RawNotification,
    zone: ZoneId = ZoneId.of("America/Sao_Paulo"),
): CaptureOutcome {
    val body = notification.bigText.ifBlank { notification.text }
    val text = listOf(notification.title, body).filter { it.isNotBlank() }.joinToString("\n")
    val plain = normalize(text)

    fun discard(reason: DiscardReason) = CaptureOutcome.Discarded(reason)
    val completed = Completed.containsMatchIn(plain)
    if (Sensitive.containsMatchIn(plain)) return discard(DiscardReason.SENSITIVE)
    if (!completed && Promotion.containsMatchIn(plain)) return discard(DiscardReason.PROMOTION)
    val notDone = NotDone.containsMatchIn(plain) ||
        (Cancelled.containsMatchIn(plain) && !Refund.containsMatchIn(plain)) ||
        (!completed && Scheduled.containsMatchIn(plain))
    if (notDone) return discard(DiscardReason.NOT_COMPLETED)

    val amount = Amount.find(text)
        ?.let { Money.parseBrl(it.groupValues[1].trimEnd('.')) }
        ?.takeIf { it > Money(0) }
        ?: return discard(DiscardReason.NO_AMOUNT)

    val type = when {
        Refund.containsMatchIn(plain) -> TransactionType.REFUND
        CardBill.containsMatchIn(plain) -> TransactionType.CARD_PAYMENT
        Incoming.containsMatchIn(plain) -> TransactionType.INCOME
        Outgoing.containsMatchIn(plain) -> TransactionType.EXPENSE
        else -> null
    }
    return CaptureOutcome.Captured(
        CaptureRecord(
            institutionId = notification.institution.id,
            receivedAt = notification.receivedAt,
            postedWhen = notification.postedWhen,
            key = notification.key,
            date = Instant.ofEpochMilli(notification.receivedAt).atZone(zone).toLocalDate(),
            text = sanitize(text),
            amount = amount,
            suggestedType = type,
            onCard = "credito" in plain && "debito" !in plain && type != TransactionType.INCOME,
        ),
    )
}
