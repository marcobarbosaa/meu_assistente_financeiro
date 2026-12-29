# Design

Status: **aprovado** em 29/12/2026. Mockup: `docs/design/proposta-visual.html`.

## Conceito
Fintech premium minimalista: uma central de inteligência pessoal, não um app de
banco. Plataforma Android, componentes Material 3 como base de comportamento,
aparência própria.

**Assinatura:** a *conta aberta*. O número principal (saldo livre) aparece sempre
como resultado de uma subtração visível: saldo, menos fatura, contas, parcelas e
metas. O app mostra de onde o número vem em vez de só afirmá-lo.

## Referências
| Fonte | Aproveitado | Rejeitado |
|---|---|---|
| Copilot Money | número com contexto, fila de revisão, colunas alinhadas | cartões claros empilhados, fala de marketing |
| Monarch | relatórios no celular, fluxo entrada→categoria, cenários | Sankey na tela inicial |
| Origin | lista neutra e densa, marca de recorrência | títulos serifados de landing |
| Nomi | contraste escuro, lista de transações | cartão em gradiente, brilhos, pílulas grandes |

## Paleta

| Token | Escuro | Claro | Uso |
|---|---|---|---|
| `background` | `#101416` | `#F4F6F5` | fundo |
| `surface` | `#191F22` | `#FFFFFF` | folhas, fila de revisão |
| `text` | `#F4F6F5` | `#101416` | texto principal |
| `textMuted` | `#929DA3` | `#53606A` | secundário |
| `accent` | `#73E2AE` | `#176B63` | ação, seleção, valor livre |
| `fill` | `#176B63` | `#176B63` | preenchimento com texto claro |
| `negative` | `#F07178` | `#B3261E` | déficit, vencido |
| `attention` | `#F2C46D` | `#855400` | revisão, perto do limite |

## Contraste (WCAG, medido)
- Escuro sobre `#101416`: texto 17,1; secundário 6,7; menta 11,7; negativo 6,5;
  atenção 11,4.
- `#176B63` sobre `#101416`: **2,9. Reprovado como texto ou ícone**; só
  preenchimento, com texto `#F4F6F5` (5,8).
- Claro sobre `#F4F6F5`: todos ≥ 5,8.
- Cor nunca é o único sinal: acompanha texto, sinal ou padrão.

## Tipografia
Manrope (OFL), embutida no APK, uma família; a licença vai em `assets/licenses`. Valores sempre com algarismos
tabulares (`tnum`), alinhados à direita.

| Estilo | sp | peso |
|---|---|---|
| Valor principal | 44 | 700 |
| Título de tela | 22 | 700 |
| Seção | 16 | 700 |
| Corpo | 15 | 500 |
| Apoio | 13 | 500 |

Mínimo 12 sp. Frases em caixa normal, sem rótulos em maiúsculas. Sinal de menos
tipográfico (−) nos valores.

## Espaçamento e forma
Grade de 4 dp: 4, 8, 12, 16, 24, 32. Margem lateral 20 dp. Raios: 4 dp em barras,
8 dp em controles, 16 dp só em folha inferior. Sem sombras; separação por espaço
e linha de 1 dp.

## Iconografia
Material Symbols (contorno, peso 400), somente onde ajuda a reconhecer: navegação,
origem do registro, ações. Sem ícone decorativo acima de título.

## Componentes
- **Conta aberta**: linhas rótulo/valor, resultado separado por traço duplo.
- **Barra de composição**: saldo dividido em comprometido e livre.
- **Linha de transação**: estabelecimento, categoria e origem, valor. Sem card.
- **Fila de revisão**: única área com superfície própria, porque pede ação.
- **Navegação inferior**: Início, Transações, Planejamento, Análises, Ajustes
  ("Ajustes" no lugar de "Configurações"). Barra própria: cada item tem a largura do rótulo e a ampliação de fonte é limitada só nela (115%; 100% abaixo de 360 dp de largura), para os rótulos não serem cortados nem se encostarem.

## Estado da informação
| Estado | Marca |
|---|---|
| Confirmado | preenchimento sólido, sem rótulo |
| Estimado | hachura diagonal + "estimado" |
| Incompleto | contorno tracejado + o que falta |
| Desatualizado | ícone de relógio + data da última atualização |

## Gráficos
Barras horizontais para categorias, linha para evolução e ritmo do orçamento,
barra empilhada única para composição. Realizado em traço sólido, projeção
tracejada. Eixo em zero nas barras. Todo gráfico leva aos lançamentos que o
formam. Sem rosca na tela inicial, sem 3D, sem gradiente.

## Estados interativos
Toque com alvo mínimo de 48 dp e ripple; foco visível; desabilitado explica o
motivo. Vazio convida à ação específica; erro diz o que houve e como resolver.

## Animações
Só em resposta a ação (abrir composição, confirmar, atualizar valor), 150 a
250 ms, respeitando a remoção de animações do sistema.

## Anti-AI slop
Sem cards dentro de cards, badges ou pontos decorativos, eyebrows, numeração sem
sequência, gradientes, vidro, brilho, raios exagerados, texto promocional, botão
sem função ou dado inventado. Regra necessária à usabilidade prevalece sobre a
estética.
