package br.com.assistentefinanceiro.domain.capture

import br.com.assistentefinanceiro.domain.model.Institution
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

// Os textos são inventados: nenhum é um formato real de banco.
class InterpreterTest {
    private val at = Instant.parse("2026-12-30T02:00:00Z").toEpochMilli() // 29/12 às 23h em São Paulo

    private fun read(text: String, title: String = "Aviso") =
        interpret(RawNotification(Institution.NUBANK, title, text, "", receivedAt = at, postedWhen = at))

    private fun captured(text: String) = (read(text) as CaptureOutcome.Captured).record

    private fun reason(text: String) = (read(text) as CaptureOutcome.Discarded).reason

    @Test
    fun `only the official bank packages are accepted`() {
        assertEquals(
            mapOf(
                "br.com.intermedium" to Institution.INTER,
                "com.nu.production" to Institution.NUBANK,
                "com.picpay" to Institution.PICPAY,
            ),
            BankPackages,
        )
        assertTrue(BankPackages.keys.all { name -> name.all { it.code < 128 } })
    }

    @Test
    fun `codes passwords and security messages are discarded`() {
        listOf(
            "Seu código de verificação é 482913. Não compartilhe.",
            "482913 é o seu codigo para aprovar R$ 10,00",
            "Sua senha foi alterada",
            "Use o token 99812 para concluir",
            "Novo dispositivo conectado à sua conta",
            "Tentativa de acesso bloqueada",
            "Código i-safe: 123456",
        ).forEach { assertEquals(DiscardReason.SENSITIVE, reason(it), it) }
    }

    @Test
    fun `advertising is discarded even with an amount`() {
        listOf(
            "Aproveite: até R$ 5.000,00 de empréstimo para você",
            "Indique um amigo e ganhe R$ 20,00",
            "Oferta: cashback de R$ 10,00 hoje",
        ).forEach { assertEquals(DiscardReason.PROMOTION, reason(it), it) }
    }

    @Test
    fun `what did not happen is discarded`() {
        listOf(
            "Compra recusada de R$ 10,00",
            "Compra não aprovada no valor de R$ 10,00",
            "Pix de R$ 5,00 agendado para amanhã",
            "Sua fatura fechou em R$ 900,00",
            "Boleto de R$ 100,00 vence amanhã",
        ).forEach { assertEquals(DiscardReason.NOT_COMPLETED, reason(it), it) }
    }

    @Test
    fun `plural secrets fraud alerts and offers are discarded`() {
        listOf(
            "Nunca informe seus códigos e senhas. Limite de R$ 10,00",
            "Você reconhece esta compra de R$ 500,00?",
            "Tentativa de compra de R$ 500,00",
            "Compra suspeita de R$ 500,00",
        ).forEach { assertEquals(DiscardReason.SENSITIVE, reason(it), it) }
        listOf(
            "Parcele suas compras a partir de R$ 50,00",
            "Seu limite foi aumentado para R$ 900,00",
            "Invista a partir de R$ 1,00",
            "Use o cupom e economize R$ 10,00",
        ).forEach { assertEquals(DiscardReason.PROMOTION, reason(it), it) }
    }

    @Test
    fun `more ways of not having happened`() {
        listOf(
            "Não foi possível concluir sua compra de R$ 80,00",
            "Pix de R$ 50,00 não foi enviado",
            "Compra cancelada no valor de R$ 50,00",
            "Compra de R$ 50,00 bloqueada",
            "Sua fatura de R$ 900,00 vence dia 10",
            "Não esqueça o pagamento da fatura de R$ 900,00",
            "Você recebeu uma cobrança de R$ 50,00",
            "Pix agendado: R$ 5,00 será enviado amanhã",
        ).forEach { assertEquals(DiscardReason.NOT_COMPLETED, reason(it), it) }
    }

    @Test
    fun `a completed movement is not lost to a word nearby`() {
        listOf(
            "Seu Pix agendado de R$ 100,00 foi enviado",
            "Pagamento agendado realizado: R$ 100,00",
            "Parcela do empréstimo debitada: R$ 300,00",
            "Pix recebido de R$ 10,00. Aproveite o app",
            "Compra de R$ 10,00 aprovada. Parcele sua fatura no app",
            "Compra de R$ 10,00 aprovada. Não reconhece? Bloqueie o cartão",
        ).forEach { captured(it) }
        assertEquals(TransactionType.REFUND, captured("Compra cancelada: estorno de R$ 10,00").suggestedType)
    }

    @Test
    fun `card bill payments and money received are recognised`() {
        listOf(
            "Você pagou sua fatura de R$ 900,00",
            "Recebemos o pagamento da sua fatura: R$ 900,00",
        ).forEach { assertEquals(TransactionType.CARD_PAYMENT, captured(it).suggestedType, it) }
        assertEquals(TransactionType.INCOME, captured("Fulano te pagou R$ 200,00").suggestedType)
        assertEquals(TransactionType.INCOME, captured("Fulano te enviou um Pix de R$ 200,00").suggestedType)
    }

    @Test
    fun `without an amount nothing is kept`() {
        assertEquals(DiscardReason.NO_AMOUNT, reason("Sua compra foi aprovada"))
        assertEquals(DiscardReason.NO_AMOUNT, reason("Compra de R$ 0,00 aprovada"))
    }

    @Test
    fun `a card purchase keeps amount date and card`() {
        val record = captured("Compra de R$ 1.234,56 no crédito em Loja Exemplo, cartão final 1234")

        assertEquals(Money(123_456), record.amount)
        assertEquals(TransactionType.EXPENSE, record.suggestedType)
        assertTrue(record.onCard)
        assertEquals(LocalDate.of(2026, 12, 29), record.date)
        assertEquals("nubank", record.institutionId)
        assertEquals("Aviso\nCompra de R$ 1.234,56 no crédito em Loja Exemplo, cartão final 1234", record.text)
    }

    @Test
    fun `suggests the type only when the text says it`() {
        assertEquals(TransactionType.INCOME, captured("Pix recebido de R$ 50,00").suggestedType)
        assertEquals(TransactionType.INCOME, captured("Você recebeu R$ 50,00").suggestedType)
        assertEquals(TransactionType.EXPENSE, captured("Pix enviado: R$ 50,00").suggestedType)
        assertEquals(TransactionType.EXPENSE, captured("Compra no débito de R$ 8,00").suggestedType)
        assertEquals(TransactionType.REFUND, captured("Estorno da compra de R$ 8,00").suggestedType)
        assertEquals(TransactionType.CARD_PAYMENT, captured("Pagamento da fatura de R$ 900,00").suggestedType)
        assertEquals(null, captured("Movimentação de R$ 3,00").suggestedType)
        assertFalse(captured("Compra no débito de R$ 8,00").onCard)
    }

    @Test
    fun `long numbers documents and contacts are masked before saving`() {
        val clean = sanitize(
            "Conta 1234567-8, CPF 123.456.789-09, CNPJ 12.345.678/0001-90, " +
                "ana@exemplo.com, (11) 91234-5678, cartão final 1234, R$ 12345,67 e R$ 1.234,56",
        )

        listOf("1234567", "456.789", "0001-90", "ana@", "91234").forEach { assertFalse(clean.contains(it), it) }
        listOf("final 1234", "R$ 12345,67", "R$ 1.234,56").forEach { assertTrue(clean.contains(it), it) }
    }

    @Test
    fun `exported samples are anonymous and not repeated`() {
        val first = captured("Compra de R$ 12,34 no débito, final 1234")
        val second = captured("Compra de R$ 56,78 no débito, final 9876")

        val text = sampleText(listOf(first, second))

        assertEquals("[Nubank]\nAviso\nCompra de R$ 99,99 no débito, final 9999\n", text)
    }

    @Test
    fun `the sample export keeps only the most recent texts`() {
        val texts = (0 until 250).map { "Compra de R$ 1,00 em " + "a".repeat(it + 1) }

        val exported = sampleText(texts.map { captured(it) })

        assertEquals(200, exported.lines().count { it == "[Nubank]" })
        assertTrue("a".repeat(250) in exported)
    }

    @Test
    fun `samples lose every digit but keep the shape`() {
        assertEquals("Compra de R$ 9.999,99 final 9999", anonymize("Compra de R$ 1.284,30 final 5521"))
    }
}
