package com.controlefinanceiro.ai.springai;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConversorRespostaAssistenteTest {

  private final ConversorRespostaAssistente conversor =
      new ConversorRespostaAssistente(Validation.buildDefaultValidatorFactory().getValidator());

  @Test
  @DisplayName("leniente: cercas, texto em volta, intent/tipo minúsculos e valor numérico")
  void leniente() {
    ConversorRespostaAssistente.Resultado r =
        conversor.converter(
            "Claro!\n```json\n{\"intent\":\"lancamento\",\"texto\":\"ok\",\"propostas\":["
                + "{\"tipo\":\"saida\",\"valor\":45.5,\"data\":\"2026-11-10\"}],\"opcoes\":[]}\n```"
                + " Pronto.");

    assertThat(r.ok()).isTrue();
    assertThat(r.resposta().intent()).isEqualTo(RespostaAssistente.Intent.LANCAMENTO);
    assertThat(r.resposta().propostas().get(0).tipo()).isEqualTo("SAIDA");
    assertThat(r.resposta().propostas().get(0).valor()).isEqualTo("45.5");
  }

  @Test
  @DisplayName("validação: sem JSON, intent inválido, LANCAMENTO sem proposta, data e valor ruins")
  void invalidos() {
    assertThat(conversor.converter("sem json nenhum").erro()).contains("objeto JSON");
    assertThat(conversor.converter("{\"intent\":\"OUTRO\",\"texto\":\"x\"}").ok()).isFalse();
    assertThat(
            conversor
                .converter("{\"intent\":\"LANCAMENTO\",\"texto\":\"x\",\"propostas\":[]}")
                .erro())
        .contains("proposta");
    assertThat(
            conversor
                .converter(
                    "{\"intent\":\"LANCAMENTO\",\"texto\":\"x\",\"propostas\":[{\"tipo\":\"SAIDA\","
                        + "\"valor\":\"10\",\"data\":\"10/11/2026\"}]}")
                .erro())
        .contains("data");
    assertThat(
            conversor
                .converter(
                    "{\"intent\":\"LANCAMENTO\",\"texto\":\"x\",\"propostas\":[{\"tipo\":\"SAIDA\","
                        + "\"valor\":\"-10\",\"data\":\"2026-11-10\"}]}")
                .erro())
        .contains("valor");
    assertThat(conversor.converter("{\"intent\":\"CONSULTA\",\"texto\":\"\"}").ok()).isFalse();
  }

  @Test
  @DisplayName("formato: JSON Schema com os campos e os intents")
  void formato() {
    assertThat(conversor.formato())
        .contains("intent")
        .contains("propostas")
        .contains("LANCAMENTO")
        .contains("ESCLARECIMENTO")
        .doesNotContain("propostasCoerentes");
  }
}
