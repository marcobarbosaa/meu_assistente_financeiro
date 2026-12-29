# Plano da fase 1: núcleo manual

Spec: `ROADMAP.md` (fase 1), `Prompt Base.txt` §7, §9, §10, `ARCHITECTURE.md`.
Execução nativa, aprovada em 29/12/2026. Branch `fase-1-nucleo-manual`.

## Decisões
- Regras, busca, validação, histórico e formato de backup ficam em `domain`.
- A UI recebe um `Ledger` imutável (contas, cartões, categorias, lançamentos) e
  calcula por funções puras. Volume pessoal cabe em memória.
- Tipos: despesa, receita, estorno, transferência, pagamento de fatura. Só
  despesa menos estorno entra em "despesas"; transferência e pagamento de fatura
  não entram. Lançamento com data futura não altera o saldo de hoje.
- Cartão: valor em aberto = compras − estornos − pagamentos. Limite disponível é
  estimativa. Ciclo de fatura e parcelas ficam para a fase 3.
- O banco nunca foi aberto por um app instalado (a fase 0 não o chama), então o
  esquema continua na versão 1, sem migração.
- Backup: JSON cifrado com AES-256-GCM, chave por PBKDF2-SHA256 (600 mil
  iterações). Restaurar substitui tudo, numa única transação, após validar.
- Bloqueio começa desligado; ocultar o conteúdo nas capturas começa ligado.
- Excluir conta ou cartão com lançamentos é recusado. Excluir categoria deixa os
  lançamentos "sem categoria".

## Foco de revisão
- Editar um lançamento não pode duplicar nem perder divisões.
- Restauração com senha errada ou arquivo danificado não altera os dados.
- Girar o aparelho no meio de um formulário não perde o que foi digitado.
- O bloqueio não pode ser contornado pelo voltar ou pela lista de recentes.
- Toque duplo em "Salvar" não cria dois lançamentos.

## Tarefas
- [x] **1. Domínio (TDD)**: `model/Models.kt`; `ledger/Balances.kt` (`balanceOf`,
  `totalBalance`, `outstandingOf`, `availableLimit`, `monthSummary`);
  `ledger/Validation.kt` (`validate(tx): List<TransactionError>`);
  `ledger/Search.kt` (`search(filter)`); `ledger/History.kt` (`changesBetween`);
  `backup/BackupCodec.kt` (`encrypt`, `decrypt`).
  Verificar: `gradlew :domain:test`.
- [x] **2. Dados (TDD instrumentado)**: entidades, DAOs, categorias iniciais,
  `FinanceRepository` (`ledger: Flow<Ledger>`, salvar, excluir, `history`,
  `export`, `restore`). Verificar: `gradlew :data:connectedDebugAndroidTest`.
- [x] **3. Telas**: Início, Transações (busca e filtros), formulário de
  lançamento com divisão, contas, cartões, categorias.
- [x] **4. Segurança**: backup e restauração por arquivo, bloqueio, `FLAG_SECURE`.
- [x] **5. Validação**: testes de fluxo, `test lint assembleDebug
  connectedDebugAndroidTest`, capturas, revisão independente, documentos.
