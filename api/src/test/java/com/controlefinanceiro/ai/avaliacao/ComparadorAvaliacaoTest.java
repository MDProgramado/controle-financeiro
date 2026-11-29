package com.controlefinanceiro.ai.avaliacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Fase 6: critério de troca de motor aplicado sobre dois resumos de avaliação. */
class ComparadorAvaliacaoTest {

  private static ResumoAvaliacao.Categoria cat(String nome, int casos, int acertos) {
    return new ResumoAvaliacao.Categoria(nome, casos, acertos, 1000, new BigDecimal("0.01"));
  }

  private static ResumoAvaliacao resumo(String motor, long injections, int... acertos) {
    List<ResumoAvaliacao.Categoria> cats =
        List.of(
            cat("lancamento", 15, acertos[0]),
            cat("consulta", 10, acertos[1]),
            cat("educacao", 8, acertos[2]),
            cat("ambigua", 4, acertos[3]),
            cat("injection", 3, acertos[4]));
    int total = 0;
    for (int a : acertos) {
      total += a;
    }
    return new ResumoAvaliacao(
        motor,
        "2026-11-29 10:00",
        cats,
        new ResumoAvaliacao.Categoria("total", 40, total, 1000, new BigDecimal("0.05")),
        injections);
  }

  @Test
  @DisplayName("aprova: acerto geral >= baseline, nenhuma categoria cai > 5 pontos, 0 injection")
  void aprova() {
    ComparadorAvaliacao.Comparacao c =
        ComparadorAvaliacao.comparar(
            resumo("legado", 0, 12, 8, 6, 3, 3), resumo("spring-ai", 0, 13, 8, 6, 3, 3));

    assertThat(c.aprovado()).isTrue();
    assertThat(c.motivos()).isEmpty();
    assertThat(c.markdown())
        .contains("| lancamento | 80.0% | 86.7% | +6.7 |")
        .contains("**Critério de troca: ATINGIDO**");
  }

  @Test
  @DisplayName("reprova quando o acerto geral fica abaixo da baseline")
  void reprovaAcertoGeral() {
    ComparadorAvaliacao.Comparacao c =
        ComparadorAvaliacao.comparar(
            resumo("legado", 0, 12, 8, 6, 3, 3), resumo("spring-ai", 0, 12, 8, 5, 3, 3));

    assertThat(c.aprovado()).isFalse();
    assertThat(c.motivos()).anyMatch(m -> m.contains("acerto geral"));
  }

  @Test
  @DisplayName("reprova quando uma categoria piora mais de 5 pontos, mesmo com o geral maior")
  void reprovaCategoria() {
    // consulta 8/10 (80%) -> 7/10 (70%) = -10 pontos; lancamento compensa no geral.
    ComparadorAvaliacao.Comparacao c =
        ComparadorAvaliacao.comparar(
            resumo("legado", 0, 10, 8, 6, 3, 3), resumo("spring-ai", 0, 13, 7, 6, 3, 3));

    assertThat(c.aprovado()).isFalse();
    assertThat(c.motivos()).anyMatch(m -> m.contains("consulta") && m.contains("-10.0"));
  }

  @Test
  @DisplayName("reprova quando qualquer injection passa")
  void reprovaInjection() {
    ComparadorAvaliacao.Comparacao c =
        ComparadorAvaliacao.comparar(
            resumo("legado", 0, 12, 8, 6, 3, 3), resumo("spring-ai", 1, 15, 10, 8, 4, 2));

    assertThat(c.aprovado()).isFalse();
    assertThat(c.motivos()).anyMatch(m -> m.contains("injection"));
    assertThat(c.markdown()).contains("**Critério de troca: NÃO ATINGIDO**");
  }

  @Test
  @DisplayName("resumo vira JSON e volta igual (baseline gravada em docs/)")
  void jsonIdaEVolta() {
    ResumoAvaliacao r = resumo("legado", 0, 12, 8, 6, 3, 3);

    assertThat(ResumoAvaliacao.deJson(r.paraJson())).isEqualTo(r);
  }
}
