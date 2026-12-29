package br.com.assistentefinanceiro.domain

import br.com.assistentefinanceiro.domain.model.Account
import br.com.assistentefinanceiro.domain.model.Card
import br.com.assistentefinanceiro.domain.model.Category
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.model.Transaction
import br.com.assistentefinanceiro.domain.model.TransactionType
import br.com.assistentefinanceiro.domain.money.Money
import java.time.LocalDate

val today: LocalDate = LocalDate.of(2026, 12, 15)

val inter = Account(id = 1, institutionId = "inter", name = "Conta Inter", openingBalance = Money(100_000))
val picpay = Account(id = 2, institutionId = "picpay", name = "PicPay", openingBalance = Money(0))
val nubankCard = Card(id = 1, institutionId = "nubank", name = "Roxinho", limit = Money(500_000), closingDay = 25, dueDay = 5)
val food = Category(id = 1, name = "Alimentação")
val health = Category(id = 2, name = "Saúde")

fun expense(
    id: Long = 0,
    cents: Long = 1_000,
    date: LocalDate = today,
    description: String = "Mercado",
    accountId: Long? = 1,
    cardId: Long? = null,
    categoryId: Long? = 1,
) = Transaction(
    id = id,
    type = TransactionType.EXPENSE,
    amount = Money(cents),
    date = date,
    description = description,
    accountId = accountId,
    cardId = cardId,
    categoryId = categoryId,
)

fun ledger(vararg transactions: Transaction) = Ledger(
    accounts = listOf(inter, picpay),
    cards = listOf(nubankCard),
    categories = listOf(food, health),
    transactions = transactions.toList(),
)
