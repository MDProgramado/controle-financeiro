package com.controlefinanceiro.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HistoricoIaTest {

  private static final String CITACAO =
      " [Guia CVM de Planejamento Financeiro — CVM, 2014-12, 01479]";

  @Test
  @DisplayName(
      "histórico antigo em JSON perde a citação só no texto; opções com travessão ficam intactas")
  void jsonSemCitacao() {
    String antigo =
        "{\"intent\":\"CONSULTA\",\"texto\":\"Priorize a reserva"
            + CITACAO
            + ".\",\"propostas\":[],\"opcoes\":[\"Sim — tenho\",\"Não\"]}";

    List<AiMessage> convertido =
        HistoricoIa.paraJson(
            List.of(new AiMessage("user", "devo investir?"), new AiMessage("assistant", antigo)));

    String json = convertido.get(1).content();
    assertThat(json).contains("\"texto\":\"Priorize a reserva.\"").doesNotContain("01479");
    assertThat(json).contains("Sim — tenho");
    assertThat(convertido.get(0).content()).isEqualTo("devo investir?");
  }

  @Test
  @DisplayName("histórico do legado (pipes) perde a citação nos dois sentidos")
  void protocoloSemCitacao() {
    String legado = "CONSULTA|Priorize a reserva" + CITACAO + ".";

    assertThat(HistoricoIa.paraProtocolo(List.of(new AiMessage("assistant", legado))))
        .extracting(AiMessage::content)
        .containsExactly("CONSULTA|Priorize a reserva.");
    assertThat(HistoricoIa.paraJson(List.of(new AiMessage("assistant", legado))).get(0).content())
        .contains("\"texto\":\"Priorize a reserva.\"");
  }

  @Test
  @DisplayName("sem citação, o histórico volta igual")
  void semCitacaoNaoMexe() {
    String json = "{\"intent\":\"CONSULTA\",\"texto\":\"Ok.\",\"propostas\":[],\"opcoes\":[]}";

    assertThat(HistoricoIa.paraJson(List.of(new AiMessage("assistant", json))).get(0).content())
        .isEqualTo(json);
  }
}
