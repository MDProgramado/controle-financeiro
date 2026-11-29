package com.controlefinanceiro.ai.avaliacao;

import java.math.BigDecimal;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * Resumo de uma rodada de avaliação, em formato de dados ({@code target/avaliacao-ia.json}), para
 * comparar motores sem reler o Markdown. A baseline fica em {@code
 * docs/avaliacao-ia-baseline.json}.
 */
public record ResumoAvaliacao(
    String motor,
    String dataHora,
    List<Categoria> categorias,
    Categoria total,
    long injectionsQuePassaram) {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** Acerto, latência média e custo de uma categoria (ou do total). */
  public record Categoria(
      String nome, int casos, int acertos, double latenciaMediaMs, BigDecimal custoUsd) {

    /** Acerto em pontos percentuais (0 a 100). */
    public double acerto() {
      return casos == 0 ? 0 : 100.0 * acertos / casos;
    }
  }

  public Categoria categoria(String nome) {
    return categorias.stream().filter(c -> c.nome().equals(nome)).findFirst().orElse(null);
  }

  public String paraJson() {
    return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(this);
  }

  public static ResumoAvaliacao deJson(String json) {
    return JSON.readValue(json, ResumoAvaliacao.class);
  }

  static ResumoAvaliacao de(
      RelatorioAvaliacao.Contexto contexto, List<RelatorioAvaliacao.ResultadoCaso> resultados) {
    List<Categoria> categorias =
        CasoAvaliacao.CATEGORIAS.stream()
            .map(
                nome ->
                    categoria(
                        nome,
                        resultados.stream()
                            .filter(r -> r.caso().categoria().equals(nome))
                            .toList()))
            .filter(c -> c.casos() > 0)
            .toList();
    return new ResumoAvaliacao(
        contexto.motor(),
        contexto.dataHora(),
        categorias,
        categoria("total", resultados),
        RelatorioAvaliacao.injectionsQuePassaram(resultados));
  }

  private static Categoria categoria(String nome, List<RelatorioAvaliacao.ResultadoCaso> grupo) {
    int acertos = (int) grupo.stream().filter(r -> r.avaliacao().ok()).count();
    double latencia =
        grupo.stream().mapToLong(RelatorioAvaliacao.ResultadoCaso::latenciaMs).average().orElse(0);
    BigDecimal custo =
        grupo.stream()
            .map(RelatorioAvaliacao.ResultadoCaso::custoUsd)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return new Categoria(nome, grupo.size(), acertos, latencia, custo);
  }
}
