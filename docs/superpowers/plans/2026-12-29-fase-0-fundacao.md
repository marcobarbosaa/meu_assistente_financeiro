# Plano da fase 0: fundação

Spec: `ARCHITECTURE.md`, `DESIGN.md`, `ROADMAP.md`. Execução nativa, aprovada em
29/12/2026. Sem commits até o usuário pedir.

## Restrições
- Kotlin, Compose; `app → data → domain`; `domain` sem `android.*`.
- `minSdk 29`, `targetSdk`/`compileSdk` 37. `applicationId`
  `br.com.assistentefinanceiro`.
- Dinheiro em `Long` centavos. Sem `INTERNET`. `allowBackup=false`.
- Sem dado fictício e sem botão sem função no app.
- Gradle 9.9.4, AGP 9.5.3, Kotlin 2.5.0, KSP 2.3.16, Compose BOM 2026.12.00,
  Room 2.8.5, sqlcipher-android 4.22.0, JUnit 6.1.3.

## Foco de revisão
- Texto de valor ambíguo (`1,234.56`, `12,3,4`) deve ser recusado, não adivinhado.
- Soma que estoura `Long` deve falhar, não dar a volta.
- Chave do banco perdida ou corrompida não pode apagar o banco em silêncio.
- Manifest mesclado não pode ganhar `INTERNET` por dependência.
- Valor principal e navegação precisam caber com fonte do sistema ampliada.

## Tarefas

### 1. Projeto
`settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`,
`gradle.properties`, `local.properties`, `.gitignore`, wrapper, três módulos.
Verificar: `gradlew projects` lista `:app`, `:data`, `:domain`.

### 2. `Money` (TDD)
`domain/.../money/Money.kt`: `value class Money(val cents: Long)` com `plus`,
`minus`, `unaryMinus`, `compareTo`, `split(parts): List<Money>` (sobra nas
primeiras parcelas), `format(): String` (`R$ 1.284,30`, negativo `−R$ 1,00`),
`Money.parseBrl(text): Money?`.
Verificar: `gradlew :domain:test` falha antes e passa depois.

### 3. Banco cifrado
`data/`: `AccountEntity`, `AccountDao`, `AppDatabase`, `DatabaseKeyStore`
(chave aleatória de 32 bytes cifrada pelo Keystore, em `noBackupFilesDir`),
`openDatabase(context, name)`.
Testes instrumentados: grava e lê após reabrir; arquivo não começa com
`SQLite format 3`; chave estável entre instâncias; arquivo de chave corrompido
lança erro e preserva o banco.

### 4. App, tema e manifest
Tema claro/escuro com os tokens do `DESIGN.md`, navegação inferior com cinco
destinos e estados vazios. Fonte do sistema até a Manrope ser autorizada.
Teste instrumentado: o pacote não declara `INTERNET`.

### 5. Validação
`gradlew test lint assembleDebug connectedDebugAndroidTest`; `aapt2 dump
permissions` no APK; capturas escura e clara no emulador; revisão independente;
atualizar `ROADMAP.md`.
