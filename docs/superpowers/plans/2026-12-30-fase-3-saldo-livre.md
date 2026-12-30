# Fase 3: saldo livre

**Objetivo:** mostrar quanto do dinheiro nas contas está livre, e quanto dá para
gastar por dia, com a conta aberta na tela.

**Spec:** `Prompt Base.txt` §7, §12–14; `ARCHITECTURE.md` §6; `DESIGN.md`.

## Decisões

Aprovadas por você em 30/12/2026:

- Cartão: desconta tudo que já foi gasto e está em fatura aberta ou fechada,
  mesmo vencendo depois do período.
- Período padrão: até a véspera do próximo salário.

Minhas, podem mudar:

- "Fatura aberta" é a que recebe uma compra feita hoje. Parcelas em faturas
  depois dela só descontam se vencerem no período; o restante aparece como
  "parcelas futuras".
- Compra no dia do fechamento entra na fatura seguinte.
- Pagamentos quitam primeiro a fatura mais antiga.
- Compra parcelada em andamento: informa o total, a data original e quantas
  parcelas já foram pagas.
- Recebimentos previstos começam desligados. Sem dia de salário informado, o
  período vai até o fim do mês.
- Conta a pagar mensal é quitada por mês de referência.
- Metas entram na fase 6; alertas e calendário, na fase 5.

## Tarefas

Cada uma com teste antes do código.

1. **Faturas e parcelas** (`domain/ledger/Invoices.kt`): `Card.invoiceMonthOf`,
   `closingDateIn`, `dueDateOf`, `Ledger.invoicesOf(cardId, today)`;
   `Transaction.installments` e `paidInstallments`; validação.
2. **Compromissos** (`domain/planning/Commitments.kt`): `Commitment`,
   `Settlement`, `pendingOccurrences(until)`, `paymentCandidates`, validação.
3. **Saldo livre** (`domain/planning/FreeBalance.kt`): `horizonEnd`,
   `freeBalance(today, options)`, `dailyLimit`.
4. **Persistência:** banco v3 com migração automática, repositório, backup v3
   lendo v1 e v2.
5. **Telas:** Início (conta aberta), Planejamento, contas a pagar, faturas do
   cartão, parcelas no lançamento, "contar no saldo livre" na conta.
6. **Revisão independente, correções, documentos.**

## Foco da revisão

- Contar duas vezes: conta paga e lançada; pagamento de fatura agendado; parcela
  dentro da fatura.
- Fechamento e vencimento em meses curtos e virada de ano.
- Parcela já paga voltando como dívida.
- Editar ou excluir o lançamento ligado a uma conta paga.
- Backup antigo e migração sem perda de dados.
