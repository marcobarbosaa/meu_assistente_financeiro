# Roadmap

Status em 30/12/2026: fases 0, 1 e 3 concluídas; fase 2 pronta, menos os parsers
por banco, que dependem de amostras reais.

Cada fase termina com APK instalável, testes passando, revisão independente e
documentos atualizados. A seguinte só começa depois disso.

- [x] **0. Fundação**: ferramentas Android em `D:\Dev\Ferramentas`, `git init`,
  projeto com três módulos, tema claro/escuro, tipo `Money`, banco cifrado,
  manifest sem `INTERNET`.
- [x] **1. Núcleo manual**: contas, cartões, categorias, transações (cadastro,
  edição, busca, filtros, divisão), Início com saldo e receitas/despesas do mês,
  backup e restauração, bloqueio por biometria e `FLAG_SECURE`.
- [ ] **2. Captura automática**
  - [x] Listener, filtro e descarte, interpretador genérico, coletor de
    amostras, fila de revisão, conciliação, estado da captura.
  - [ ] Parser do Inter, depois Nubank e PicPay, sobre amostras reais.
- [x] **3. Saldo livre**: compromissos, faturas e fechamento, parcelas, saldo
  livre explicado, limite diário.
  - Ficou para depois: hachura do estado "estimado" (hoje só o texto); aviso de
    capturas pendentes no saldo livre (estado "incompleto"); confirmação em
    "Reabrir"; aviso ao cadastrar primeiro vencimento no passado.
- [ ] **4. Importação**
  - [x] CSV e OFX, prévia, duplicidades, histórico e desfazer.
  - [ ] XLSX.
  - [ ] PDF: depende de arquivos reais e de aprovar uma biblioteca nova.
  - Ficou para depois: corrigir tipo da linha na própria prévia; escolher a
    linha de cabeçalho do CSV; escolher a conta num OFX com várias (hoje é
    recusado); recalcular o ajuste de "manter o saldo" quando o valor é editado;
    mensagem própria se a conta original de um lançamento convertido foi excluída.
- [ ] **5. Contas a pagar**
  - [x] Linha digitável e código de barras (digitados ou colados), dígitos
    verificadores, pagamento assistido, calendário, recorrências, alertas.
  - [ ] Câmera, imagem e PDF: dependem de aprovar bibliotecas novas.
- [x] **6. Planejamento**: orçamentos, metas, valores a receber.
- [ ] **7. Captura complementar**: OCR, compartilhamento, comprovantes de
  e-mail, widget.
- [ ] **8. Inteligência**: análises locais, projeções, simuladores de compra e
  imprevistos, patrimônio, relatórios, retrospectiva, PDF/CSV.
- [ ] **9. Entrega**: auditoria de segurança e visual, desempenho, APK final
  assinado e guia de instalação.

## Pendências suas

- [ ] Informar modelo e versão do Android do aparelho (`minSdk` atual: 29).
- [ ] Confirmar se `Prompt Base.txt` está completo (termina na seção 30).
- [ ] Fase 2: instalar o APK, ligar a captura e enviar o arquivo de
  "Exportar amostras" depois de alguns dias de uso.
- [ ] Na fase 4: extratos e faturas reais, anonimizados.

## Limitações da pesquisa

- O vídeo da DesignCode não pôde ser lido (sem transcrição acessível).
- O link da Monarch no Prompt Base retorna 404; usei
  `monarch.com/blog/june-product-update`.
