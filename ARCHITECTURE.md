# Arquitetura

Status: **aprovada** em 29/12/2026. Fontes de requisitos: `Prompt Base.txt` e `Orquestração.txt`.

## 1. Abordagens consideradas

| Abordagem | Ganho | Custo |
|---|---|---|
| A. Módulo único, separado por pacotes | Build simples e rápido | Nada impede a regra financeira de depender da UI ou do Android |
| **B. Três módulos: `domain`, `data`, `app` (escolhida)** | Regras e parsers em Kotlin puro, testáveis sem emulador; fronteiras garantidas pelo build | Algum mapeamento entre camadas |
| C. Um módulo por funcionalidade | Isolamento máximo | Excesso de configuração para um app de um usuário |

## 2. Módulos

```
domain/   Kotlin puro (JVM). Dinheiro, modelos, parsers, conciliação,
          categorização, cálculos, projeções, simuladores. Sem android.*
data/     Room + SQLCipher, repositórios, backup/restauração.
app/      Compose, navegação, NotificationListenerService, ACTION_SEND,
          OCR, câmera, widget, lembretes (WorkManager/AlarmManager).
```

Dependências: `app → data → domain`. Novas instituições entram pelo catálogo de
pacotes (`BankPackages`), com interpretador próprio quando houver amostras, e
`StatementImporter` na importação.

## 3. Stack

Kotlin, Jetpack Compose, coroutines/Flow, Room sobre SQLCipher, WorkManager,
CameraX, ML Kit (texto e código de barras, modelos embutidos), PdfBox-Android,
leitor XLSX próprio (zip + XML, evita Apache POI). Injeção de dependências manual
no início; Hilt só se o grafo justificar. Versões fixadas em
`gradle/libs.versions.toml`. Ferramentas em `D:\Dev\Ferramentas`, preparadas por
`scripts/setup-toolchain.ps1`; `scripts/env.ps1` ajusta só o processo atual.

`minSdk 29` (a confirmar com o seu aparelho); `targetSdk 37`, `compileSdk 37.2`.

## 4. Modelo de dados

Princípio: **evidência separada de movimentação**.

- `source_record`: o que chegou (notificação, linha de extrato, comprovante, OCR,
  manual), com origem, lote, instituição, campos interpretados e confiança.
- `transaction`: a movimentação canônica, ligada a uma ou mais evidências.
- `transaction_split`, `transaction_history`: divisão por categoria e auditoria.
- `account`, `card`. Fatura e parcela não são gravadas: saem dos lançamentos
  (`installments`, `paidInstallments` e, no pagamento, a fatura quitada).
- `commitment` (conta a pagar ou a receber, uma vez ou todo mês) e `settlement`
  (mês resolvido, com ou sem lançamento).
- `bill_slip` (boleto): o boleto de um mês de um `commitment`; um boleto avulso cria a
  própria conta. `subscription` guarda só a resposta sobre uma cobrança que se
  repete; as cobranças saem dos lançamentos.
- `budget` (teto por mês, geral ou por categoria), `goal` e `goal_entry` (aporte ou
  retirada), `receivable` e `receivable_payment` (um lançamento paga uma dívida ou uma
  conta, nunca as duas). `investment` fica para depois.
- `category`, `category_rule`, `import_batch`.

Desfazer uma importação remove as evidências do lote; a movimentação só é
apagada se ficar sem nenhuma evidência.

Dinheiro: `Long` em centavos, nunca `Double`/`Float`. Datas: `receivedAt`
(instante) separado de `effectiveDate` (data local, `America/Sao_Paulo`).

## 5. Ingestão

```
fonte → filtro de origem → descarte sensível → parser → evidência
      → conciliação → movimentação | fila de revisão
```

### Notificações
1. Pacote fora da lista (`br.com.intermedium`, `com.nu.production`,
   `com.picpay`) ou instituição desativada: ignorado sem ler o conteúdo.
2. Código de autenticação, senha, token, segurança ou propaganda: descartado,
   nada é gravado.
3. Recusada, agendada, lembrete ou sem valor: também descartado. Fica só a
   contagem por motivo.
4. O resto é persistido com o texto higienizado e vai para revisão. Nesta fase
   **nada vira lançamento sozinho**: há um interpretador genérico, não validado
   com textos reais, e os parsers por banco vêm com as amostras.
5. Repetição: mesma instituição, mesma chave de notificação e mesmo texto, com o
   mesmo horário ou até 2 minutos depois. Notificações diferentes nunca se
   juntam, para duas compras iguais não virarem uma.

A coleta de amostras troca todo dígito por 9, mostra o texto para o usuário
apagar nomes e grava num arquivo escolhido por ele.

Os identificadores foram conferidos na Play Store. Em `Prompt Base.txt`,
`com.picpay` está escrito com um `а` cirílico; copiar aquele texto para o código
faria o filtro nunca casar.

### Importação
CSV e OFX primeiro; XLSX e PDF depois. Sempre com prévia e confirmação. PDF com
senha é aberto em memória e a senha não é salva.

OFX e CSV estão prontos (limite de 5 MB e 5.000 linhas). O CSV tem as colunas
adivinhadas pelo cabeçalho, com ajuste manual. Parsers por banco vêm com
arquivos reais anonimizados.

**Decisões minhas, podem mudar:**

- Só linhas novas vêm marcadas. Repetida é a de mesmo identificador, data e
  valor (ou data, valor e descrição) já importada no mesmo destino. Parecida é a
  de mesmo valor, sentido compatível e até 2 dias; desmarcada, fica ligada ao
  lançamento.
- Na dúvida a linha vem desmarcada, "confira antes de marcar": valor positivo em
  fatura sem dizer que é estorno, ou pagamento de fatura que pode ser outra conta.
- Linhas de saldo são ignoradas e contadas. OFX com mais de uma conta ou em outra
  moeda é recusado.
- Quando o saldo da conta mudaria, você escolhe entre atualizar e manter (o que
  ajusta o saldo inicial). Não há opção padrão. Excluir um lançamento importado
  devolve a parte dele no ajuste; editar o valor depois muda o saldo.
- Em fatura, a linha de pagamento não entra: ele vem pelo extrato da conta.
  Compras e estornos de fatura vencida sem pagamento registrado vêm desmarcados.
- A outra ponta de uma transferência própria já registrada vira transferência, a
  menos que você recuse; desfazer devolve o lançamento como era.
- A categoria é a usada por último na mesma descrição.
- Desfazer exclui o que a importação criou, inclusive o editado depois. Se uma
  importação posterior usa os mesmos lançamentos, ela é desfeita antes. Excluir
  um lançamento libera a linha para nova importação.

### Boletos, calendário e recorrências
Linha digitável ou código de barras, colados ou digitados, com os dígitos
verificadores conferidos (layout FEBRABAN). Câmera, imagem e PDF esperam a
aprovação de bibliotecas novas (CameraX, ML Kit, PdfBox).

**Decisões minhas, podem mudar:**

- O valor e o vencimento do boleto substituem os da conta prevista naquele mês
  (na conta única, os da própria conta), para não contar duas vezes. Conta de
  consumo não traz vencimento: você informa.
- Contas previstas sem boleto até 20 dias da data são oferecidas, e é preciso
  responder. Boleto parecido com fatura ou com conta já paga gera aviso.
- Nada vira "pago" sozinho. Lançamento parecido marca "provavelmente pago";
  copiar a linha, "pagamento em verificação" por até 3 dias após a primeira cópia.
- Três cobranças mensais com o mesmo nome e valores até 30% diferentes viram
  sugestão. Só cobrança em conta pode entrar nas contas previstas; no cartão ela
  já está na fatura, e só vai ao calendário depois de confirmada como assinatura.
- Avisos usam o agendador do próprio Android (sem biblioteca), começam
  desligados, não levam valores e não aparecem na tela bloqueada. Há um aviso
  antes, outro no dia e um só para os meses acumulados de uma conta.

## 6. Conciliação e regras financeiras

- Correspondência por identificador (FITID, ID do Pix) é automática.
- Sem identificador: instituição, valor exato, janela de datas, tipo e
  similaridade do estabelecimento. Acima do limiar, liga; faixa intermediária,
  pede confirmação; abaixo, cria nova. Nas notificações (fase 2) sempre pergunta:
  mesmo banco, mesmo valor, até 2 dias e tipo compatível.
- A outra ponta de uma transferência própria é oferecida tanto na fila (até 10
  minutos) quanto já registrada como receita ou despesa (até 1 dia), que então
  vira transferência, com histórico.
- Sem tipo reconhecido, o usuário precisa escolher. A conta só vem preenchida
  quando é única e o texto não deixa dúvida entre débito e crédito.
- Transferência entre contas próprias não é receita nem despesa.
- Compra no crédito é despesa na data da compra; pagar a fatura é transferência.
- Boleto aberto no banco não é pago. Exige evidência.
- Saldo livre = saldo das contas marcadas para contar − faturas − contas a
  pagar até o fim do período (inclusive atrasadas) − lançamentos agendados
  − guardado em metas
  (+ recebimentos previstos, se ativado).
  Aprovado em 30/12/2026:
  - descontam a fatura aberta e as fechadas, mesmo vencendo depois do período;
    parcelas em faturas adiante só se vencerem nele, e o resto é informado;
  - o período padrão vai até a véspera do próximo salário.
- Compra no dia do fechamento entra na fatura seguinte. Pagamento quita da mais
  antiga até a fatura que indica; sobra é ignorada, porque costuma ser compra
  não registrada. Pagamento agendado acima das faturas conhecidas também é
  descontado.
- Conta prevista é resolvida por mês de referência. Lançamento que deixa de ser
  despesa (ou receita) reabre o que resolvia.
  **Decisão minha, pode mudar:** recebimentos previstos começam desativados,
  para o número nunca depender de dinheiro que não entrou; atrasados ou que
  parecem já recebidos não somam.
- Limite diário = saldo livre antes do gasto de hoje ÷ dias até o fim do período
  (nunca negativo); o gasto de hoje consome a cota de hoje.
- Todo valor carrega um estado: confirmado, estimado, incompleto ou
  desatualizado. Total que inclui estimativa é estimativa.

### Planejamento
**Decisões minhas, podem mudar:**

- Orçamento avisa a partir de 80%. A projeção do fim do mês aparece do dia 7 em
  diante, como estimativa; parcelas, contas, estornos e devoluções não entram no ritmo.
- Orçamento repetido vale até outro o substituir; valor zero encerra.
- Meta não cria lançamento. O guardado sai do saldo livre, salvo quando fica numa
  conta que já não entra nele.
- Empréstimo, reembolso e divisão voltam como estorno, não como receita; uma receita
  ligada a eles vira estorno.
- No previsto, para de somar o que parece já ter entrado: lançamento do valor exato,
  estorno ou entrada que cite quem deve.
- No orçamento, devolução de dívida de mês anterior não abate o mês atual; a de compra
  dividida abate cada categoria na proporção.
- Previsão de meta sem contribuição informada exige aportes em dois meses diferentes.

## 7. Segurança e privacidade

- **Sem permissão `INTERNET`.** Removida também do manifest mesclado
  (`tools:node="remove"`), porque o ML Kit envia métricas de uso ao Google
  ([termos](https://developers.google.com/ml-kit/terms)). Validar no APK final
  com `aapt dump permissions` e testar o OCR nessa condição.
- Banco cifrado (SQLCipher), chave protegida pelo Android Keystore. Chave perdida
  ou ilegível com banco existente gera erro; nada é recriado. O SQLCipher não
  apaga arquivo cifrado corrompido (há teste que trava isso).
- Bloqueio por biometria/credencial do aparelho; `FLAG_SECURE` configurável.
  Sair do app sempre bloqueia, inclusive para o seletor de arquivos.
- Valores têm teto de R$ 1 bilhão na entrada e no backup, para as somas não
  estourarem.
- Testes de aparelho apagam os dados: o Gradle só os roda em emulador.
- `allowBackup=false`. Nenhum dado financeiro em log.
- Notificações do app sem valores na tela bloqueada.
- Sem número completo de cartão, CVV ou senha.
- **Backup e restauração cifrados por senha, para arquivo escolhido por você.**
  Não está no Prompt Base, mas sem servidor e sem backup do sistema, perder o
  aparelho é perder tudo.

## 8. Restrições do Android

- A captura não é sincronização bancária: notificação perdida, desativada ou com
  o serviço encerrado pelo fabricante não volta. O app mostrará a última captura
  e avisará de falhas.
- APK instalado fora de loja pode exigir "Permitir configurações restritas" para
  liberar o acesso a notificações (Android 13+).
- Verificação de desenvolvedor: instalação por `adb` não exige verificação
  ([FAQ](https://developer.android.com/developer-verification/guides/faq)). A
  mesma FAQ diz que instalação avulsa direta ainda não é afetada; a expansão
  global está prevista para 2027.

## 9. Testes

- `domain`: testes unitários escritos antes do código, com casos de centavos,
  virada de mês, fechamento de fatura, parcelas e duplicidades.
- Parsers: fixtures de notificações e extratos **reais anonimizados**. Sem
  amostra real, o parser é marcado como não validado.
- `data`: testes de migração do Room.
- `app`: testes de fluxo no emulador e auditoria visual por captura.

## 10. Subagentes

Após aprovação, o agente principal implementa o núcleo. Subagentes entram quando
a tarefa for independente (ex.: um parser por instituição, em isolamento) e na
revisão independente ao fim de cada fase. Nunca dois no mesmo arquivo.
