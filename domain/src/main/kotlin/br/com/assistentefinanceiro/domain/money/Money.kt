package br.com.assistentefinanceiro.domain.money

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sign

/** Valor em reais guardado em centavos. Contas que estouram `Long` falham. */
@Serializable
@JvmInline
value class Money(val cents: Long) : Comparable<Money> {
    operator fun plus(other: Money) = Money(Math.addExact(cents, other.cents))

    operator fun minus(other: Money) = Money(Math.subtractExact(cents, other.cents))

    operator fun unaryMinus() = Money(Math.negateExact(cents))

    override fun compareTo(other: Money) = cents.compareTo(other.cents)

    /** Dentro do teto aceito na entrada; acima dele as somas poderiam estourar Long. */
    val withinLimit: Boolean get() = cents in -MAX_CENTS..MAX_CENTS

    /** Divide em [parts] parcelas que somam o total; a sobra vai nas primeiras. */
    fun split(parts: Int): List<Money> {
        require(parts > 0) { "parts must be positive" }
        val base = cents / parts
        val remainder = cents % parts
        return List(parts) { index ->
            Money(if (index < abs(remainder)) base + remainder.sign else base)
        }
    }

    /** `R$ 1.284,30`; negativos com o sinal de menos tipográfico. */
    fun format(): String {
        val reais = abs(cents / 100).toString().reversed().chunked(3).joinToString(".").reversed()
        val fraction = abs(cents % 100).toString().padStart(2, '0')
        val signal = if (cents < 0) "\u2212" else ""
        return "${signal}R$ $reais,$fraction"
    }

    companion object {
        /** R$ 1 bilhão. */
        private const val MAX_CENTS = 100_000_000_000L

        private val BRL = Regex(
            """[\s\u00a0]*([-\u2212])?[\s\u00a0]*(?:R\$)?[\s\u00a0]*([1-9]\d{0,2}(?:\.\d{3})+|\d+)(?:,(\d{1,2}))?[\s\u00a0]*""",
        )

        /** Lê um valor no formato brasileiro. Texto ambíguo ou inválido devolve `null`. */
        fun parseBrl(text: String): Money? {
            val match = BRL.matchEntire(text) ?: return null
            val (signal, integer, fraction) = match.destructured
            val reais = integer.replace(".", "").toLongOrNull() ?: return null
            if (reais > MAX_CENTS / 100) return null
            val cents = reais * 100 + fraction.padEnd(2, '0').toLong()
            return Money(if (signal.isEmpty()) cents else -cents).takeIf { it.withinLimit }
        }
    }
}
