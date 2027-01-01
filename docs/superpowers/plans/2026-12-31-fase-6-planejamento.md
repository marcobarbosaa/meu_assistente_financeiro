# Fase 6: planejamento

Execução direta nesta sessão, teste antes do código em `domain`, uma revisão
independente ao final. Sem dependência nova.

## Regras

- Orçamento: geral (`categoryId = null`) ou por categoria, por mês. Um
  orçamento repetido vale do mês dele em diante, até outro; um avulso vale só
  no mês. Valor zero encerra a repetição sem apagar o histórico.
- Usado: despesas menos estornos até hoje, respeitando a divisão por categoria.
  Transferência e pagamento de fatura ficam fora. Parcelado conta na compra.
- Alerta a partir de 80%; estourado acima de 100%.
- Projeção a partir do dia 7: contas pagas e agendamentos como estão, o resto
  no ritmo do mês; no geral, soma as contas previstas ainda em aberto.
- Meta: acumulado é a soma de aportes e retiradas. Desconta do saldo livre,
  salvo se fica numa conta que já não entra nele.
- A receber: pessoa, tipo, valor, prazo opcional, pagamentos parciais. Ligado a
  um lançamento, o valor pago é o do lançamento. Empréstimo, reembolso e divisão
  são recebidos como estorno; pagamento esperado, como receita.

## Tarefas

1. `domain/planning/Budgets.kt`, `Goals.kt`, `Receivables.kt` e testes.
2. Saldo livre, calendário, lembretes e backup (versão 6).
3. Banco versão 6 (migração automática), DAO, repositório e testes.
4. Telas em Planejamento e resumo no Início.
