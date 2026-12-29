# Roadmap

Status em 29/12/2026: plano e proposta visual aprovados; fase 0 concluída.

Cada fase termina com APK instalável, testes passando, revisão independente e
documentos atualizados. A seguinte só começa depois disso.

- [x] **0. Fundação**: ferramentas Android em `D:\Dev\Ferramentas`, `git init`,
  projeto com três módulos, tema claro/escuro, tipo `Money`, banco cifrado,
  manifest sem `INTERNET`.
- [ ] **1. Núcleo manual**: contas, cartões, categorias, transações (cadastro,
  edição, busca, filtros, divisão), Início com saldo e receitas/despesas do mês,
  backup e restauração, bloqueio por biometria e `FLAG_SECURE`.
- [ ] **2. Captura automática**: listener, filtro e descarte, coletor de
  amostras, parser do Inter, depois Nubank e PicPay, fila de revisão,
  conciliação, estado da captura.
- [ ] **3. Saldo livre**: compromissos, faturas e fechamento, parcelas, saldo
  livre explicado, limite diário.
- [ ] **4. Importação**: CSV e OFX, depois XLSX e PDF, prévia, duplicidades,
  histórico e desfazer.
- [ ] **5. Contas a pagar**: boletos (linha digitável, código de barras, PDF,
  imagem, dígitos verificadores), pagamento assistido, calendário, recorrências
  e assinaturas, alertas.
- [ ] **6. Planejamento**: orçamentos, metas, valores a receber.
- [ ] **7. Captura complementar**: OCR, compartilhamento, comprovantes de
  e-mail, widget.
- [ ] **8. Inteligência**: análises locais, projeções, simuladores de compra e
  imprevistos, patrimônio, relatórios, retrospectiva, PDF/CSV.
- [ ] **9. Entrega**: auditoria de segurança e visual, desempenho, APK final
  assinado e guia de instalação.

## Pendências suas

- [ ] Autorizar o download da fonte Manrope (hoje o app usa a do sistema).
- [ ] Informar modelo e versão do Android do aparelho (`minSdk` atual: 29).
- [ ] Confirmar se `Prompt Base.txt` está completo (termina na seção 30).
- [ ] Na fase 2: amostras de notificações reais (o coletor do app ajuda).
- [ ] Na fase 4: extratos e faturas reais, anonimizados.

## Limitações da pesquisa

- O vídeo da DesignCode não pôde ser lido (sem transcrição acessível).
- O link da Monarch no Prompt Base retorna 404; usei
  `monarch.com/blog/june-product-update`.
