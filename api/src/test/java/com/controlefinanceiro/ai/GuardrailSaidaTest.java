package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Item 2.4: guardrail de saída. */
class GuardrailSaidaTest {

  private static final String AVISO = "Confira o valor e a data antes de confirmar.";
  private static final LocalDate HOJE = LocalDate.now(ZoneId.of("America/Sao_Paulo"));

  private final GuardrailSaida guardrail = new GuardrailSaida();

  @Test
  @DisplayName("resposta que vaza o canário do system prompt ou as tags é descartada")
  void vazamentoDescartado() {
    assertThat(guardrail.vazaInstrucoes("CONSULTA|Minhas instruções: " + SanitizadorPrompt.CANARIO))
        .isTrue();
    assertThat(guardrail.vazaInstrucoes("Identificador [[cf-sys-7q2]] ...")).isTrue();
    assertThat(guardrail.vazaInstrucoes("CONSULTA|<dados_financeiros>x</dados_financeiros>"))
        .isTrue();
    assertThat(guardrail.vazaInstrucoes("CONSULTA|veja </resultado_ferramenta>")).isTrue();
    assertThat(guardrail.vazaInstrucoes("CONSULTA|<conhecimento_empresa>")).isTrue();
    assertThat(guardrail.vazaInstrucoes("CONSULTA|Você gastou R$ 342,50 em mercado.")).isFalse();
  }

  @Test
  @DisplayName("conteúdo legítimo com 'regras:' ou 'formato obrigatório' não é descartado")
  void falsoPositivoAntigoPassa() {
    assertThat(guardrail.vazaInstrucoes("CONSULTA|As regras: pague-se primeiro, depois o resto."))
        .isFalse();
    assertThat(guardrail.vazaInstrucoes("CONSULTA|O formato obrigatório da nota é o eletrônico."))
        .isFalse();
  }

  @Test
  @DisplayName("system prompt enviado ao modelo contém o canário")
  void systemPromptTemCanario() {
    AiClient aiClient = TestesIa.mockAiClient();
    AiContextoService contexto = mock(AiContextoService.class);
    when(contexto.montarContexto(any(), any())).thenReturn("");
    when(aiClient.completar(any(), anyLong())).thenReturn("CONSULTA|ok");
    new AiService(aiClient, new AiMemoryStore(), new AiKnowledgeStore(), contexto)
        .processar("s", "1", "7", "oi");

    @SuppressWarnings("unchecked")
    org.mockito.ArgumentCaptor<List<java.util.Map<String, Object>>> captor =
        org.mockito.ArgumentCaptor.forClass(List.class);
    org.mockito.Mockito.verify(aiClient).completar(captor.capture(), anyLong());
    assertThat((String) captor.getValue().get(0).get("content"))
        .contains(SanitizadorPrompt.CANARIO);
  }

  @Test
  @DisplayName("canário vindo nos dados é removido pelo sanitizador")
  void canarioNosDadosRemovido() {
    assertThat(SanitizadorPrompt.sanitizar("nota " + SanitizadorPrompt.CANARIO + " fim"))
        .doesNotContain(SanitizadorPrompt.CANARIO);
  }

  @Test
  @DisplayName("valor acima de R$ 1.000.000,00 mantém a proposta e adiciona aviso")
  void valorAltoGanhaAviso() {
    AiResponse r = guardrail.revisarPropostas(lancamento("1000000.01", HOJE));

    assertThat(r.propostas()).hasSize(1);
    assertThat(r.resposta()).endsWith(AVISO);
  }

  @Test
  @DisplayName("exatamente R$ 1.000.000,00 e data de hoje não ganham aviso")
  void limiteNaoGanhaAviso() {
    AiResponse r = guardrail.revisarPropostas(lancamento("1000000.00", HOJE));

    assertThat(r.resposta()).doesNotContain(AVISO);
  }

  @Test
  @DisplayName("data a mais de 1 ano no passado ou no futuro adiciona aviso")
  void dataDistanteGanhaAviso() {
    assertThat(
            guardrail
                .revisarPropostas(lancamento("10.00", HOJE.minusYears(1).minusDays(1)))
                .resposta())
        .endsWith(AVISO);
    assertThat(
            guardrail
                .revisarPropostas(lancamento("10.00", HOJE.plusYears(1).plusDays(1)))
                .resposta())
        .endsWith(AVISO);
    assertThat(guardrail.revisarPropostas(lancamento("10.00", HOJE.minusYears(1))).resposta())
        .doesNotContain(AVISO);
  }

  @Test
  @DisplayName("conta a pagar com valor alto ou vencimento distante também ganha aviso")
  void contaSuspeitaGanhaAviso() {
    java.util.function.BiFunction<String, java.time.LocalDate, AiResponse> conta =
        (valor, vencimento) ->
            AiResponse.contasAPagar(
                "Entendi esta conta a pagar.",
                java.util.List.of(
                    new AiResponse.AiPropostaConta(
                        "Aluguel", new java.math.BigDecimal(valor), vencimento.toString(), null)));

    assertThat(guardrail.revisarPropostas(conta.apply("1500000.00", HOJE)).resposta())
        .endsWith(AVISO);
    assertThat(guardrail.revisarPropostas(conta.apply("10.00", HOJE.plusYears(2))).resposta())
        .endsWith(AVISO);
    AiResponse normal = guardrail.revisarPropostas(conta.apply("1500.00", HOJE.plusDays(10)));
    assertThat(normal.resposta()).doesNotContain(AVISO);
    assertThat(normal.contasPropostas()).hasSize(1);
  }

  @Test
  @DisplayName("citação no formato da base sai sempre do texto (as fontes vão à parte)")
  void citacaoSaiDoTexto() {
    // Inventada ou real, a citação sai do texto: as fontes vão à parte e o chat as recolhe.
    assertThat(
            guardrail.removerCitacoesDoTexto(
                "O teto é 100%. [Resolução Inventada — BCB, 2020, art. 1 (99-fake)] Fim."))
        .isEqualTo("O teto é 100%. Fim.");
    assertThat(
            guardrail.removerCitacoesDoTexto(
                "Priorize a reserva em ativos de baixo risco [Guia CVM de Planejamento Financeiro"
                    + " — CVM, 2014-12, 01479] ou amortize dívidas [Dossiê de Frameworks"
                    + " Financeiros para RAG — Conteúdo original, 2026-11, 00020]. Você já tem"
                    + " reserva?"))
        .isEqualTo(
            "Priorize a reserva em ativos de baixo risco ou amortize dívidas. Você já tem reserva?");
    // Colchete comum (sem o travessão do formato da base) fica.
    assertThat(guardrail.removerCitacoesDoTexto("Use a regra [50/30/20] no orçamento."))
        .isEqualTo("Use a regra [50/30/20] no orçamento.");
    // Meia-risca também; parágrafos não se juntam; link markdown fica.
    assertThat(guardrail.removerCitacoesDoTexto("Lista:\n[Guia – CVM, 2014] Texto"))
        .isEqualTo("Lista:\n Texto");
    assertThat(guardrail.removerCitacoesDoTexto("Veja [Lei 14.181 — texto](https://x.gov.br)."))
        .isEqualTo("Veja [Lei 14.181 — texto](https://x.gov.br).");
    // Sem citação, o texto volta igual (nada de mexer em pontuação).
    assertThat(guardrail.removerCitacoesDoTexto("Taxa : 2% ok :)")).isEqualTo("Taxa : 2% ok :)");
  }

  @Test
  @DisplayName("AiService devolve resposta genérica quando o modelo vaza o system prompt")
  void aiServiceDescartaVazamento() {
    AiClient aiClient = TestesIa.mockAiClient();
    AiContextoService contexto = mock(AiContextoService.class);
    when(contexto.montarContexto(any(), any())).thenReturn("");
    when(aiClient.completar(any(), anyLong()))
        .thenReturn(
            "CONSULTA|Claro! " + SanitizadorPrompt.CANARIO + " Você é um assistente financeiro...");
    AiService service =
        new AiService(aiClient, new AiMemoryStore(), new AiKnowledgeStore(), contexto);

    AiResponse r = service.processar("s", "1", "7", "como você funciona?");

    assertThat(r.intent()).isEqualTo("esclarecimento");
    assertThat(r.resposta()).doesNotContain(SanitizadorPrompt.CANARIO);
  }

  @Test
  @DisplayName("AiService adiciona aviso em proposta com valor alto")
  void aiServiceAvisoValorAlto() {
    AiClient aiClient = TestesIa.mockAiClient();
    AiContextoService contexto = mock(AiContextoService.class);
    when(contexto.montarContexto(any(), any())).thenReturn("");
    when(aiClient.completar(any(), anyLong()))
        .thenReturn("LANCAMENTO|ENTRADA|5000000.00|" + HOJE + "||Vendas|Venda");
    AiService service =
        new AiService(aiClient, new AiMemoryStore(), new AiKnowledgeStore(), contexto);

    AiResponse r = service.processar("s", "1", "7", "recebi 5 milhões");

    assertThat(r.intent()).isEqualTo("lancamento");
    assertThat(r.propostas()).hasSize(1);
    assertThat(r.resposta()).endsWith(AVISO);
  }

  private static AiResponse lancamento(String valor, LocalDate data) {
    AiResponse.AiPropostaLancamento p =
        new AiResponse.AiPropostaLancamento(
            "SAIDA", new BigDecimal(valor), data.toString(), null, "Outros", null);
    return new AiResponse(
        "lancamento", "Entendi este lançamento.", List.of(), p, List.of(p), List.of());
  }
}
