# Fase 5: contas a pagar

**Objetivo:** boletos, pagamento assistido, calendário, recorrências e alertas,
sem biblioteca nova.

**Requisitos:** `Prompt Base.txt`, seções 15, 16, 17 e 26.

## Restrições

- `app → data → domain`; dinheiro em `Long`.
- Nada contado duas vezes; dado ausente no código fica para o usuário.
- O app não paga e abrir o banco não confirma pagamento.
- Aviso sem valor e sem nome de conta na tela bloqueada.
- Sem dependência nova: câmera, imagem e PDF ficam fora.

## Partes

1. `domain/billing`: leitura da linha digitável e do código de barras (boleto
   bancário e arrecadação), estados e validação.
2. `domain/planning`: boleto substitui o mês da conta; calendário, avisos e
   recorrências.
3. `data`: `bill_slip` e `subscription`, migração 4 → 5, backup versão 5.
4. `app`: novo boleto, pagamento assistido, calendário, recorrências, alertas
   (`JobScheduler`).
5. Revisão independente, correções, validação completa e emulador.

## Vetores de teste

Exemplos do layout de arrecadação da FEBRABAN (versão 8) e do manual de cobrança
do Santander (abril/2025).

## Fora desta entrega

Lembretes por item, grade mensal no calendário, detecção de recorrência anual ou
semanal.
