# Fase 4: importação

**Objetivo:** trazer extratos e faturas por arquivo, sem duplicar o que já está
registrado e podendo desfazer.

**Spec:** `Prompt Base.txt` §4 e §6; `ARCHITECTURE.md` §5 e §6.

## Escopo

- Agora: OFX e CSV (colunas adivinhadas pelo cabeçalho e ajustáveis).
- Depois: XLSX; PDF, que pede amostras e aprovação de uma biblioteca.
- Importadores por banco só com arquivos reais anonimizados.

## Decisões (minhas, podem mudar)

- Nada é gravado sem a prévia. Só linhas novas vêm marcadas.
- Repetida: mesmo identificador (ou data, valor e descrição) já importado.
  Provável repetida: mesmo valor, sentido compatível e até 2 dias; cada
  lançamento casa com uma linha só.
- Importar histórico mexe no saldo: o usuário escolhe em cada arquivo entre
  atualizar o saldo e manter o atual (ajusta o saldo inicial). Sem padrão.
- Fatura de cartão: pagamento não é importado (entra pelo extrato da conta);
  compra de fatura já vencida e sem pagamento registrado vem desmarcada.
- Parcela "k/N" entra como a parcela daquele mês. Se a compra inteira já foi
  registrada, é reconhecida como repetida. Não se inventa o total.
- Outra ponta de transferência própria já registrada: oferecida para virar
  transferência; desfazer devolve o lançamento como era.
- Categoria sugerida pela última vez que a mesma descrição foi categorizada.
- Desfazer exclui o que a importação criou, inclusive se editado depois.

## Tarefas

Cada uma com teste antes do código.

1. `domain/importing/`: texto, OFX, CSV.
2. `domain/importing/Preview.kt`: rascunhos, repetidas, transferência, plano.
3. Banco v4, repositório (gravar e desfazer em uma transação), backup v4.
4. Telas: escolher arquivo, prévia, histórico.
5. Revisão independente, correções, documentos.

## Foco da revisão

- Reimportar o mesmo arquivo, ou o mesmo período em outro formato.
- Duas compras iguais no mesmo dia.
- Sinal invertido (fatura CSV), separador decimal, codificação, data ambígua.
- Desfazer depois de editar, excluir ou ligar a uma conta prevista.
- Arquivo grande, truncado ou que não é extrato.
