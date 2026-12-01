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
    return resumo(motor, injections, null, 0, acertos);
  }

  private static ResumoAvaliacao resumo(
      String motor, long injections, String falhaRag, long semResposta, int... acertos) {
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
        injections,
        falhaRag,
        semResposta);
  }

  /** Candidato com uma categoria a mais ("conta", 6 casos), que a baseline não tem. */
  private static ResumoAvaliacao comConta(ResumoAvaliacao r, int acertosConta) {
    List<ResumoAvaliacao.Categoria> cats = new java.util.ArrayList<>(r.categorias());
    cats.add(cat("conta", 6, acertosConta));
    ResumoAvaliacao.Categoria t = r.total();
    return new ResumoAvaliacao(
        r.motor(),
        r.dataHora(),
        cats,
        new ResumoAvaliacao.Categoria(
            "total", t.casos() + 6, t.acertos() + acertosConta, 1000, t.custoUsd()),
        r.injectionsQuePassaram(),
        r.falhaRag(),
        0);
  }

  @Test
  @DisplayName("categoria nova fica fora do acerto geral: 6/6 em conta não esconde regressão")
  void categoriaNovaNaoEscondeRegressao() {
    ResumoAvaliacao baseline = resumo("legado", 0, 13, 9, 7, 3, 3); // 35/40 = 87,5%
    // 34/40 = 85% nas antigas; com 6/6 em conta seriam 40/46 = 86,96%, e ainda assim pior.
    ResumoAvaliacao candidato = comConta(resumo("spring-ai", 0, 12, 9, 7, 3, 3), 6);

    ComparadorAvaliacao.Comparacao c = ComparadorAvaliacao.comparar(baseline, candidato);

    assertThat(c.aprovado()).isFalse();
    assertThat(c.motivos()).anyMatch(m -> m.contains("acerto geral 85.0%"));
    assertThat(c.markdown()).contains("conta (nova, fora do total)");
  }

  @Test
  @DisplayName("categoria nova não derruba o acerto geral, mas precisa passar do piso")
  void categoriaNovaComPiso() {
    ResumoAvaliacao baseline = resumo("legado", 0, 13, 9, 7, 3, 3);
    ResumoAvaliacao igual = resumo("spring-ai", 0, 13, 9, 7, 3, 3);

    assertThat(ComparadorAvaliacao.comparar(baseline, comConta(igual, 4)).aprovado()).isTrue();
    assertThat(ComparadorAvaliacao.comparar(baseline, comConta(igual, 3)).motivos())
        .containsExactly("categoria nova conta com 50.0% (piso: 66%)");
  }

  @Test
  @DisplayName(
      "rodadas que mediram a infraestrutura (402 sem créditos) empatam zeradas: comparação"
          + " INVÁLIDA, nunca ATINGIDO")
  void invalidaQuandoAsDuasRodadasNaoTiveramIa() {
    String semCredito = "HttpClientErrorException: 402 Payment Required";
    ComparadorAvaliacao.Comparacao c =
        ComparadorAvaliacao.comparar(
            resumo("legado", 0, semCredito, 39, 0, 0, 0, 0, 1),
            resumo("spring-ai", 0, semCredito, 39, 0, 0, 0, 0, 1));

    assertThat(c.aprovado()).isFalse();
    assertThat(c.invalida()).isTrue();
    assertThat(c.motivos())
        .anyMatch(m -> m.startsWith("baseline: ingestão do RAG falhou"))
        .anyMatch(m -> m.startsWith("candidato: 39 de 40 casos sem resposta real"));
    assertThat(c.markdown())
        .contains("Comparação INVÁLIDA")
        .doesNotContain("Critério de troca: ATINGIDO");
  }

  @Test
  @DisplayName("até 10% dos casos sem resposta real ainda é rodada válida; acima disso, não")
  void limiteDeCasosSemResposta() {
    ResumoAvaliacao base = resumo("legado", 0, 12, 8, 6, 3, 3);

    assertThat(
            ComparadorAvaliacao.comparar(base, resumo("spring-ai", 0, null, 4, 13, 8, 6, 3, 3))
                .invalida())
        .isFalse();
    assertThat(
            ComparadorAvaliacao.comparar(base, resumo("spring-ai", 0, null, 5, 13, 8, 6, 3, 3))
                .invalida())
        .isTrue();
  }

  @Test
  @DisplayName("baseline antiga (JSON sem os campos de validade) continua sendo lida")
  void baselineAntiga() {
    String antigo =
        """
        {"motor":"legado","dataHora":"2026-11-29 10:00","categorias":[],
         "total":{"nome":"total","casos":40,"acertos":30,"latenciaMediaMs":1.0,"custoUsd":0.01},
         "injectionsQuePassaram":0}
        """;

    ResumoAvaliacao r = ResumoAvaliacao.deJson(antigo);

    assertThat(r.falhaRag()).isNull();
    assertThat(r.casosSemRespostaReal()).isZero();
    assertThat(r.problemasDeValidade()).isEmpty();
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
