# Fase 2: captura automática — plano

**Objetivo:** ler notificações do Inter, Nubank e PicPay, descartar o que não é
movimentação e levar o resto para uma fila de revisão, sem contar nada duas vezes.

**Spec:** `ARCHITECTURE.md` §4 a §7 e `Prompt Base.txt` §2, §3 e §6.

## Decisões

- **Nenhuma captura vira lançamento sozinha.** Não há amostra real de
  notificação, então há um único interpretador genérico, não validado. Ele sugere
  valor, tipo e cartão; quem registra é o usuário. Interpretadores por
  instituição entram quando houver amostras.
- Pacote filtrado antes de ler o conteúdo. Mensagem sensível, propaganda, texto
  sem valor e operação não concluída (recusada, agendada, lembrete de
  vencimento) são descartados sem gravar; fica só a contagem por motivo.
- Texto gravado é higienizado: sequências de 5 ou mais dígitos, CPF, CNPJ,
  e-mail e telefone viram `•••`.
- A evidência (`source_record`) é separada do lançamento. Está pendente enquanto
  não for ignorada nem ligada; excluir o lançamento a devolve à fila.
- Repetição (atualização ou releitura da mesma notificação): mesma instituição e
  texto, com o mesmo horário da notificação ou recebidos em menos de 10 s.
- Conciliação sempre pede confirmação: mesmo valor, até 2 dias, mesma
  instituição e tipo compatível. Pix saindo de um banco e entrando em outro, com
  o mesmo valor em até 10 min, é oferecido como transferência.
- Banco passa para a versão 2 com migração automática; os dados da fase 1 ficam.
- Backup passa para o formato 2 e inclui as evidências; o formato 1 continua
  sendo restaurado.
- "Exportar amostras" troca todo dígito por 9, mostra o texto para revisão (nomes
  precisam ser apagados à mão) e grava no arquivo que o usuário escolher.

## Foco da revisão

1. Senha, código, token ou propaganda nunca são gravados.
2. Notificação atualizada ou relida na reconexão não duplica a evidência.
3. Confirmar uma captura já registrada à mão não conta o valor duas vezes.
4. A migração preserva os dados da fase 1.
5. Transferência entre contas próprias não vira receita mais despesa.

## Tarefas

- [x] 1. `domain/capture`: pacotes, filtro, higienização, interpretador genérico.
- [x] 2. `domain`: repetição, correspondências, par de transferência, backup 2.
- [x] 3. `data`: tabela `source_record`, migração 1→2 com teste, repositório.
- [x] 4. `app`: `BankNotificationListener`, ajustes de captura, estado, amostras.
- [x] 5. `app`: fila de revisão, confirmação pelo formulário, aviso no Início.
- [x] 6. Teste ponta a ponta no emulador, telas, revisão independente, documentos.

## Revisão e desvios

Revisão independente em 29/12/2026: 8 achados importantes e 4 menores,
corrigidos com teste. Mudou em relação ao texto acima:

- A repetição passou a exigir a mesma chave de notificação, com janela de 2
  minutos (antes, 10 segundos sem chave).
- Lançamento já ligado a outra captura continua sendo oferecido, com aviso.
- Sem tipo reconhecido, o formulário obriga a escolher.
- A transferência própria também é oferecida quando a outra ponta já foi
  registrada.
- A exportação de amostras leva no máximo os 200 textos mais recentes.

Não verificado: textos reais dos três bancos; comportamento no aparelho de uso
(economia de bateria, "Permitir configurações restritas").
