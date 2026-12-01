package com.controlefinanceiro.ai;

import java.math.BigDecimal;
import java.util.List;

/**
 * Resposta da IA (fase 4 — OpenRouter + Gemma 4). O contrato espelha o que o frontend consome
 * (lib/ai/types.ts).
 *
 * <p>Valores monetários usam {@link BigDecimal} (R1: nunca {@code double}/{@code float} no código).
 *
 * <p>Uma mesma mensagem pode conter VÁRIOS lançamentos (ex.: "salário 2400, aluguel 900, luz
 * 100..."). Nesse caso {@link #propostas()} traz todos, e {@link #proposta()} traz o primeiro
 * (compatibilidade com o fluxo de lançamento único).
 */
public record AiResponse(
    String intent,
    String resposta,
    List<AiConsultaDado> dados,
    AiPropostaLancamento proposta,
    List<AiPropostaLancamento> propostas,
    List<String> opcoes,
    List<AiCitacao> citacoes,
    List<AiPropostaConta> contasPropostas) {

  /**
   * Intent "conta_a_pagar": a IA propõe criar contas a pagar (nunca grava; o usuário confirma). Os
   * campos novos ficam no fim e vazios nos outros intents (contrato retrocompatível).
   */
  public static final String INTENT_CONTA_A_PAGAR = "conta_a_pagar";

  public AiResponse {
    contasPropostas = contasPropostas == null ? List.of() : contasPropostas;
  }

  public AiResponse(
      String intent,
      String resposta,
      List<AiConsultaDado> dados,
      AiPropostaLancamento proposta,
      List<AiPropostaLancamento> propostas,
      List<String> opcoes,
      List<AiCitacao> citacoes) {
    this(intent, resposta, dados, proposta, propostas, opcoes, citacoes, List.of());
  }

  public AiResponse(
      String intent,
      String resposta,
      List<AiConsultaDado> dados,
      AiPropostaLancamento proposta,
      List<AiPropostaLancamento> propostas,
      List<String> opcoes) {
    this(intent, resposta, dados, proposta, propostas, opcoes, List.of(), List.of());
  }

  /** Resposta de intent "conta_a_pagar" com as contas propostas. */
  public static AiResponse contasAPagar(String resposta, List<AiPropostaConta> contas) {
    return new AiResponse(
        INTENT_CONTA_A_PAGAR, resposta, List.of(), null, List.of(), List.of(), List.of(), contas);
  }

  public AiResponse comCitacoes(List<AiCitacao> novasCitacoes) {
    return new AiResponse(
        intent, resposta, dados, proposta, propostas, opcoes, novasCitacoes, contasPropostas);
  }

  /** Cópia com outro texto de resposta (o contrato JSON não muda). */
  public AiResponse comResposta(String novaResposta) {
    return new AiResponse(
        intent, novaResposta, dados, proposta, propostas, opcoes, citacoes, contasPropostas);
  }

  public record AiCitacao(
      String sourceId, String titulo, String organizacao, String vigencia, String dispositivo) {}

  public record AiConsultaDado(String label, BigDecimal valor) {}

  /**
   * Conta a pagar proposta pela IA.
   *
   * @param vencimento ISO yyyy-MM-dd
   * @param categoriaSugerida texto livre da IA; a categoria real é escolhida/resolvida ao criar
   */
  public record AiPropostaConta(
      String descricao, BigDecimal valor, String vencimento, String categoriaSugerida) {}

  public record AiPropostaLancamento(
      String tipo,
      BigDecimal valor,
      String data,
      String categoriaId,
      String categoriaSugerida,
      String descricao) {}
}
