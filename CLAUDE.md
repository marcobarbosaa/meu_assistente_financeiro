# Assistente financeiro pessoal

App Android nativo, uso pessoal, local e offline. Sem iOS, web ou PWA.
Requisitos: `Prompt Base.txt`, `Orquestração.txt`. Ver `ARCHITECTURE.md`,
`DESIGN.md`, `ROADMAP.md`.

## Arquitetura
`app → data → domain`. `domain` é Kotlin puro, sem `android.*`.

## Regras financeiras
- Dinheiro em `Long` (centavos). Nunca `Double`/`Float`.
- Transferência própria e pagamento de fatura não são receita nem despesa.
- Nada de contar compromisso duas vezes (parcela dentro da fatura, boleto pago).
- Total com parcela estimada é exibido como estimado.
- Não inventar dado ausente; incerteza vai para revisão.
- Abrir o app do banco não confirma pagamento.

## Segurança
- Sem permissão `INTERNET` no manifest mesclado.
- Filtrar pacote antes de ler a notificação; descartar senha, código, token,
  propaganda e mensagem de segurança sem persistir.
- Sem dado financeiro em log, fixture real não anonimizada ou memória do agente.
- Sem acessibilidade para ler telas, API bancária privada ou engenharia reversa.

## Convenções
Código e identificadores em inglês; interface em pt-BR. O app é de um só
idioma: textos ficam junto da tela que os usa, e `strings.xml` guarda só o que
o sistema lê. Compose sem lógica financeira.

## Validação
```powershell
. .\scripts\env.ps1; $env:ANDROID_SERIAL='emulator-5554'; .\gradlew.bat test lint assembleDebug connectedDebugAndroidTest
```

`connectedDebugAndroidTest` desinstala o app testado e apaga os dados dele: rode
só no emulador, nunca com o aparelho de uso como destino.

Teste antes do código em `domain`. Antes de concluir tarefa: testes, lint e build.
Antes de concluir tela: emulador, captura e comparação com `DESIGN.md`.

## Processo
Uma fase do `ROADMAP.md` por vez. Atualizar os documentos quando uma decisão for
aprovada.
