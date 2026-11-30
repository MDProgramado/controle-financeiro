package com.controlefinanceiro.ai.springai;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Saída estruturada do motor Spring AI (substitui o protocolo de pipes do legado). O modelo
 * responde SOMENTE com este JSON; {@link ConversorRespostaAssistente} converte e valida.
 */
public record RespostaAssistente(
    @NotNull @JsonPropertyDescription("LANCAMENTO, CONSULTA, ESCLARECIMENTO ou CONTA_A_PAGAR")
        Intent intent,
    @NotBlank
        @Size(max = 4000)
        @JsonPropertyDescription(
            "Resposta ao usuário em português do Brasil; valores no formato R$ 1.234,56")
        String texto,
    @JsonPropertyDescription("Propostas de lançamento (só quando intent = LANCAMENTO)")
        List<@NotNull @Valid PropostaIa> propostas,
    @JsonPropertyDescription("Opções curtas de resposta (só quando intent = ESCLARECIMENTO)")
        List<@NotBlank @Size(max = 120) String> opcoes,
    @JsonPropertyDescription("Contas a pagar propostas (só quando intent = CONTA_A_PAGAR)")
        List<@NotNull @Valid PropostaContaIa> contas) {

  /** Sem contas a pagar (os intents anteriores ao CONTA_A_PAGAR). */
  public RespostaAssistente(
      Intent intent, String texto, List<PropostaIa> propostas, List<String> opcoes) {
    this(intent, texto, propostas, opcoes, List.of());
  }

  public enum Intent {
    LANCAMENTO,
    CONSULTA,
    ESCLARECIMENTO,
    CONTA_A_PAGAR
  }

  /** Conta a pagar proposta (nunca gravada pela IA; o usuário confirma). */
  public record PropostaContaIa(
      @NotBlank @Size(max = 200) @JsonPropertyDescription("Descrição curta da conta")
          String descricao,
      @NotBlank
          @Size(max = 30)
          @JsonPropertyDescription("Valor positivo, ex.: \"1500.00\" ou \"1.500,00\"")
          String valor,
      @NotNull
          @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}")
          @JsonPropertyDescription("Data de vencimento YYYY-MM-DD")
          String vencimento,
      @Size(max = 80) @JsonPropertyDescription("Categoria curta sugerida")
          String categoriaSugerida) {}

  /** Lançamento proposto (nunca gravado pela IA; o usuário confirma). */
  public record PropostaIa(
      @NotNull @Pattern(regexp = "ENTRADA|SAIDA") @JsonPropertyDescription("ENTRADA ou SAIDA")
          String tipo,
      @NotBlank
          @Size(max = 30)
          @JsonPropertyDescription("Valor positivo, ex.: \"2400.00\" ou \"2.400,00\"")
          String valor,
      @NotNull
          @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}")
          @JsonPropertyDescription("Data YYYY-MM-DD; sem data informada, use a data de hoje")
          String data,
      @Size(max = 80) @JsonPropertyDescription("Categoria curta sugerida") String categoriaSugerida,
      @Size(max = 200) @JsonPropertyDescription("Descrição curta") String descricao) {}

  /** LANCAMENTO exige ao menos uma proposta. */
  @JsonIgnore
  @AssertTrue(message = "intent LANCAMENTO exige ao menos uma proposta")
  public boolean isPropostasCoerentes() {
    return intent != Intent.LANCAMENTO || (propostas != null && !propostas.isEmpty());
  }

  /** CONTA_A_PAGAR exige ao menos uma conta. */
  @JsonIgnore
  @AssertTrue(message = "intent CONTA_A_PAGAR exige ao menos uma conta")
  public boolean isContasCoerentes() {
    return intent != Intent.CONTA_A_PAGAR || (contas != null && !contas.isEmpty());
  }
}
