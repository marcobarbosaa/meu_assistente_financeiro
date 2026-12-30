package br.com.assistentefinanceiro.domain.capture

import br.com.assistentefinanceiro.domain.model.CaptureRecord
import br.com.assistentefinanceiro.domain.model.Institution

private const val MASK = "•••"

// A ordem importa: documentos e contatos antes das sequências soltas de dígitos.
private val Private = listOf(
    Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+"""),
    Regex("""\d{2}\.\d{3}\.\d{3}/\d{4}-\d{2}"""),
    Regex("""\d{3}\.\d{3}\.\d{3}-\d{2}"""),
    Regex("""\(\d{2}\)\s?9?\d{4}-?\d{4}"""),
    // Cinco dígitos ou mais, exceto quando são os reais de um valor (seguidos de centavos).
    Regex("""(?<![\d,])\d{5,}(?!\d|,\d{2})"""),
)

/** Mascara o que o app não precisa guardar. Os quatro finais do cartão ficam. */
fun sanitize(text: String): String = Private.fold(text) { result, pattern -> pattern.replace(result, MASK) }

/** Para amostras que saem do aparelho: mantém o formato e apaga todos os números. */
fun anonymize(text: String): String = text.replace(Regex("""\d"""), "9")

/** Amostras para compartilhar: sem números e sem repetições. Nomes o usuário apaga. */
fun sampleText(captures: List<CaptureRecord>): String = captures
    .map { "[${Institution.labelOf(it.institutionId)}]\n${anonymize(it.text)}\n" }
    .distinct()
    // Um arquivo para ler e apagar nomes: as mais recentes bastam.
    .takeLast(200)
    .joinToString("\n")
