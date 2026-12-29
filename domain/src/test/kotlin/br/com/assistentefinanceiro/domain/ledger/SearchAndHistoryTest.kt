package br.com.assistentefinanceiro.domain.ledger

import br.com.assistentefinanceiro.domain.expense
import br.com.assistentefinanceiro.domain.ledger
import br.com.assistentefinanceiro.domain.model.Split
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.today
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SearchAndHistoryTest {
    private val pharmacy = expense(id = 1, cents = 4_250, description = "Farmácia São João", categoryId = 2)
    private val market = expense(id = 2, cents = 10_000, description = "Mercado", date = today.minusDays(40))
    private val onCard = expense(id = 3, cents = 2_000, description = "Cinema", accountId = null, cardId = 1)
    private val book = ledger(market, pharmacy, onCard)

    private fun ids(filter: TransactionFilter) = book.search(filter).map { it.id }

    @Test
    fun `lists newest first`() {
        assertEquals(listOf(3L, 1L, 2L), ids(TransactionFilter()))
    }

    @Test
    fun `text ignores accents and case and matches notes`() {
        assertEquals(listOf(1L), ids(TransactionFilter(text = "farmacia sao")))
        val noted = ledger(market.copy(notes = "presente"))
        assertEquals(1, noted.search(TransactionFilter(text = "PRESENTE")).size)
    }

    @Test
    fun `text that is an amount matches the value`() {
        assertEquals(listOf(1L), ids(TransactionFilter(text = "42,50")))
    }

    @Test
    fun `combines period institution card category and type`() {
        assertEquals(listOf(3L, 1L), ids(TransactionFilter(from = today.minusDays(7), to = today)))
        assertEquals(listOf(3L), ids(TransactionFilter(institutionId = "nubank")))
        assertEquals(listOf(1L, 2L), ids(TransactionFilter(institutionId = "inter")))
        assertEquals(listOf(3L), ids(TransactionFilter(cardId = 1)))
        assertEquals(listOf(1L), ids(TransactionFilter(categoryId = 2)))
        assertEquals(emptyList<Long>(), ids(TransactionFilter(type = TransactionType.INCOME)))
    }

    @Test
    fun `category filter looks inside splits`() {
        val split = market.copy(categoryId = null, splits = listOf(Split(1, Money(9_000)), Split(2, Money(1_000))))

        assertEquals(1, ledger(split).search(TransactionFilter(categoryId = 2)).size)
    }

    @Test
    fun `history names what changed`() {
        val edited = pharmacy.copy(amount = Money(5_000), categoryId = 1, description = "Farmácia")

        assertEquals(
            listOf(
                Change("Valor", "R$ 42,50", "R$ 50,00"),
                Change("Descrição", "Farmácia São João", "Farmácia"),
                Change("Categoria", "Saúde", "Alimentação"),
            ),
            book.changesBetween(pharmacy, edited),
        )
        assertEquals(emptyList<Change>(), book.changesBetween(pharmacy, pharmacy))
    }
}
