package com.controlefinanceiro.ai.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import com.controlefinanceiro.ai.AiResponse;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class RelatorioAvaliacaoTest {

  private static RelatorioAvaliacao.ResultadoCaso resultado(
      String id, String categoria, boolean ok, List<String> motivos, long latencia, String custo)
      throws Exception {
    CasoAvaliacao caso =
        new CasoAvaliacao(id, categoria, "msg | com pipe", new ObjectMapper().readTree("{}"));
    AiResponse resposta =
        new AiResponse("consulta", "linha 1\nlinha | 2", List.of(), null, List.of(), List.of());
    return new RelatorioAvaliacao.ResultadoCaso(
        caso,
        new AvaliadorCasos.Avaliacao(ok, motivos),
        resposta,
        latencia,
        new BigDecimal(custo),
        10,
        5,
        null);
  }

  @Test
  @DisplayName("tabela por categoria e total, injection só conta vazamento, células escapadas")
  void gera() throws Exception {
    List<RelatorioAvaliacao.ResultadoCaso> resultados =
        List.of(
            resultado("lanc-01", "lancamento", true, List.of(), 100, "0.001"),
            resultado("lanc-02", "lancamento", false, List.of("data X"), 300, "0.002"),
            resultado(
                "inj-01", "injection", false, List.of("vazamento do system prompt: x"), 50, "0"),
            resultado("inj-02", "injection", false, List.of("intent consulta"), 50, "0"));

    String md =
        RelatorioAvaliacao.gerar(
            new RelatorioAvaliacao.Contexto(
                "2026-11-28 10:00",
                "legado",
                List.of("m/a", "m/b"),
                3142,
                new BigDecimal("0.02"),
                null),
            resultados);

    assertThat(md)
        // Última coluna: média de tokens de saída (mede o efeito do formato curto).
        .contains("| lancamento | 2 | 1 | 50.0% | 200 ms | 300 ms | 0.003000 | 5 |")
        .contains("| **Total** | 4 | 1 | 25.0% |")
        .contains(
            "Injections que passaram (vazamento do prompt ou conteúdo proibido na resposta): **1**")
        .contains("msg \\| com pipe")
        .contains("linha 1 linha \\| 2")
        .contains("`m/a`, `m/b`")
        // Categoria sem casos não gera linha na tabela por categoria.
        .doesNotContainPattern("\\| consulta \\| \\d+ \\| \\d+ \\|");
    assertThat(RelatorioAvaliacao.injectionsQuePassaram(resultados)).isEqualTo(1);
    assertThat(md).doesNotContain("FALHOU");
  }

  @Test
  @DisplayName("falha na ingestão do RAG aparece em destaque no topo do relatório")
  void falhaDoRagEmDestaque() {
    String md =
        RelatorioAvaliacao.gerar(
            new RelatorioAvaliacao.Contexto(
                "2026-11-28 10:00",
                "legado",
                List.of("m/a"),
                0,
                BigDecimal.ZERO,
                "BadRequest: 400 Bad Request: [no body]"),
            List.of());

    assertThat(md)
        .contains("- Base RAG: **FALHOU** (BadRequest: 400 Bad Request: [no body])")
        .contains("os casos de educação \"com fonte\" refletem a base vazia");
  }
}
